package org.moxie.confer.proxy.noise;

import java.util.Optional;

/**
 * The proxy's side of one client's Noise session, from the handshake through
 * the encrypted channel it establishes.
 *
 * A responder is not safe for concurrent use: callers serialize the messages
 * they read, and separately the messages they encrypt.
 */
public interface NoiseResponder {

  /**
   * @param message the next handshake message from the client
   * @param payload data to carry in the reply, if the handshake calls for one
   * @return the reply to send, if the handshake calls for one
   * @throws NoiseException if the message is malformed or does not authenticate
   */
  Optional<byte[]> readHandshakeMessage(byte[] message, byte[] payload) throws NoiseException;

  /**
   * @return whether the handshake is complete, and the channel can carry messages
   */
  boolean isEstablished();

  /**
   * @return the ciphertext to send the client
   */
  byte[] encrypt(byte[] plaintext);

  /**
   * @param ciphertext the next message from the client
   * @throws NoiseException if the ciphertext does not authenticate
   */
  byte[] decrypt(byte[] ciphertext) throws NoiseException;

}
