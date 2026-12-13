package org.moxie.confer.proxy.noise;

/**
 * A Noise message from the client is malformed, does not authenticate, or
 * carries a key the handshake cannot proceed with.
 */
public class NoiseException extends Exception {

  public NoiseException(Throwable cause) {
    super(cause);
  }
}
