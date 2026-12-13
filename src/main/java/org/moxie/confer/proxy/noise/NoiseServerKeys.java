package org.moxie.confer.proxy.noise;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.moxie.noise.keys.NoiseKeyPair;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.XECPrivateKey;
import java.security.interfaces.XECPublicKey;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The proxy's static Noise keys: one pair for each handshake it speaks.
 */
public class NoiseServerKeys {

  private static final String LEGACY_KEY_ALGORITHM = "X25519";
  private static final int    LEGACY_KEY_LENGTH    = 32;

  private final KeyPair                   legacyKeyPair;
  private final Map<String, NoiseKeyPair> hybridKeyPairs;
  private final String                    manifest;

  private NoiseServerKeys(KeyPair legacyKeyPair, Map<String, NoiseKeyPair> hybridKeyPairs, ObjectMapper mapper) {
    this.legacyKeyPair  = legacyKeyPair;
    this.hybridKeyPairs = hybridKeyPairs;
    this.manifest       = createManifest(mapper);
  }

  public static NoiseServerKeys generate(ObjectMapper mapper) {
    try {
      KeyPair                   legacyKeyPair  = KeyPairGenerator.getInstance(LEGACY_KEY_ALGORITHM).generateKeyPair();
      Map<String, NoiseKeyPair> hybridKeyPairs = new LinkedHashMap<>();

      for (String protocolName : HybridNoiseResponder.PROTOCOL_NAMES) {
        hybridKeyPairs.put(protocolName, HybridNoiseResponder.getProtocol(protocolName).generateStaticKeyPair());
      }

      return new NoiseServerKeys(legacyKeyPair, hybridKeyPairs, mapper);
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError(LEGACY_KEY_ALGORITHM + " algorithm not available", e);
    }
  }

  /**
   * @param protocolName the Noise protocol a client asked for by name, or
   *                     empty for a client that predates the choice
   * @return a responder for a new connection, or empty if the proxy does not
   *         speak the protocol
   */
  public Optional<NoiseResponder> createResponder(Optional<String> protocolName) {
    if (protocolName.isEmpty() || protocolName.get().equals(LegacyNoiseResponder.PROTOCOL_NAME)) {
      return Optional.of(new LegacyNoiseResponder(getLegacyPrivateKey()));
    }

    return Optional.ofNullable(hybridKeyPairs.get(protocolName.get()))
                   .map(keyPair -> new HybridNoiseResponder(HybridNoiseResponder.getProtocol(protocolName.get()), keyPair));
  }

  /**
   * @return the X25519 static public key, in the little-endian encoding Noise puts on the wire
   */
  public byte[] getLegacyPublicKey() {
    if (legacyKeyPair.getPublic() instanceof XECPublicKey publicKey) {
      byte[] bigEndian = publicKey.getU().toByteArray();
      byte[] raw       = new byte[LEGACY_KEY_LENGTH];

      for (int i = 0; i < bigEndian.length && i < raw.length; i++) {
        raw[i] = bigEndian[bigEndian.length - 1 - i];
      }

      return raw;
    }

    throw new IllegalStateException("Expected XECPublicKey");
  }

  /**
   * The serialized {@link NoiseKeyManifest}:
   *
   *   {"version":1,"keyDigests":{"Noise_NX1mlkem_MLKEM1024+P521_AESGCM_SHA512":"...", ...}}
   *
   * The attestation binds the digest of these exact bytes, and clients hash
   * the manifest as they receive it, so it is serialized once and these
   * bytes are the ones sent.
   *
   * @return the manifest JSON
   */
  public String getManifest() {
    return manifest;
  }

  private String createManifest(ObjectMapper mapper) {
    Map<String, String> keyDigests = new LinkedHashMap<>();

    keyDigests.put(LegacyNoiseResponder.PROTOCOL_NAME, digest(getLegacyPublicKey()));

    for (Map.Entry<String, NoiseKeyPair> keyPair : hybridKeyPairs.entrySet()) {
      keyDigests.put(keyPair.getKey(), digest(keyPair.getValue().getPublicKey().serialize()));
    }

    try {
      return mapper.writeValueAsString(new NoiseKeyManifest(NoiseKeyManifest.VERSION, keyDigests));
    } catch (JsonProcessingException e) {
      throw new AssertionError("Noise key manifest cannot be serialized", e);
    }
  }

  private static String digest(byte[] publicKey) {
    try {
      return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(publicKey));
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError("SHA-256 algorithm not available", e);
    }
  }

  private byte[] getLegacyPrivateKey() {
    if (legacyKeyPair.getPrivate() instanceof XECPrivateKey privateKey) {
      return privateKey.getScalar().orElseThrow(() ->
        new IllegalStateException("Cannot extract scalar from XECPrivateKey")
      );
    }

    throw new IllegalStateException("Expected XECPrivateKey");
  }
}
