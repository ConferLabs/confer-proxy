package org.moxie.confer.proxy.noise;

import org.moxie.noise.CipherStatePair;
import org.moxie.noise.HandshakeState;
import org.moxie.noise.InvalidMessageException;
import org.moxie.noise.NoiseProtocol;
import org.moxie.noise.keys.NoiseKeyPair;
import org.moxie.noise.pattern.Role;

import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Optional;

/**
 * The post-quantum handshake: NX1 with every Diffie-Hellman replaced by an
 * encapsulation to a hybrid of ML-KEM-1024 and a Diffie-Hellman function.
 *
 *   -> e
 *   <- ekem, s    carrying the attestation
 *   -> skem
 *
 * The client chooses the Diffie-Hellman function by the protocol it names.
 * The proxy proves it holds its static key by decapsulating what the client
 * sends to it, so the client knows it has reached the attested key only once
 * the proxy answers over the channel.
 */
public class HybridNoiseResponder implements NoiseResponder {

  /**
   * Every protocol a client may name. Each has static keys of its own.
   */
  public static final List<String> PROTOCOL_NAMES = List.of("Noise_NX1mlkem_MLKEM1024+448_AESGCM_SHA512",
                                                            "Noise_NX1mlkem_MLKEM1024+P384_AESGCM_SHA512",
                                                            "Noise_NX1mlkem_MLKEM1024+P521_AESGCM_SHA512");

  private final HandshakeState handshake;

  private CipherStatePair ciphers;

  /**
   * @param protocol one of the protocols in {@link #PROTOCOL_NAMES}
   * @param staticKeyPair the proxy's static key pair for that protocol
   */
  public HybridNoiseResponder(NoiseProtocol protocol, NoiseKeyPair staticKeyPair) {
    this.handshake = HandshakeState.newBuilder(protocol, Role.RESPONDER)
                                   .setLocalStaticKeyPair(staticKeyPair)
                                   .build();
  }

  /**
   * @param protocolName one of {@link #PROTOCOL_NAMES}
   */
  public static NoiseProtocol getProtocol(String protocolName) {
    try {
      return NoiseProtocol.forName(protocolName);
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError(protocolName + " not available", e);
    }
  }

  @Override
  public Optional<byte[]> readHandshakeMessage(byte[] message, byte[] payload) throws NoiseException {
    try {
      handshake.readMessage(message);

      Optional<byte[]> reply = Optional.empty();

      if (handshake.getAction() == HandshakeState.Action.WRITE_MESSAGE) {
        reply = Optional.of(handshake.writeMessage(payload));
      }

      if (handshake.getAction() == HandshakeState.Action.SPLIT) {
        this.ciphers = handshake.split();
      }

      return reply;
    } catch (InvalidMessageException | InvalidKeyException e) {
      throw new NoiseException(e);
    }
  }

  @Override
  public boolean isEstablished() {
    return ciphers != null;
  }

  @Override
  public byte[] encrypt(byte[] plaintext) {
    return ciphers.getSender().encryptWithAd(null, plaintext);
  }

  @Override
  public byte[] decrypt(byte[] ciphertext) throws NoiseException {
    try {
      return ciphers.getReceiver().decryptWithAd(null, ciphertext);
    } catch (InvalidMessageException e) {
      throw new NoiseException(e);
    }
  }
}
