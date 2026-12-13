package org.moxie.confer.proxy.noise;

import java.util.Map;

/**
 * The document clients receive alongside the attestation: the SHA-256 of
 * every static public key, base64 encoded, under the name of the Noise
 * protocol the key serves. The handshake carries the key itself.
 */
public record NoiseKeyManifest(int version, Map<String, String> keyDigests) {

  public static final int VERSION = 1;

}
