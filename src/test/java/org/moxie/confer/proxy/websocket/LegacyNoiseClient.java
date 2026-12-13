package org.moxie.confer.proxy.websocket;

import com.southernstorm.noise.protocol.CipherStatePair;
import com.southernstorm.noise.protocol.HandshakeState;
import org.moxie.confer.proxy.noise.LegacyNoiseResponder;

import javax.crypto.BadPaddingException;
import javax.crypto.ShortBufferException;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * The initiator's side of the X25519 handshake, as a client that predates
 * the hybrid one speaks it.
 */
class LegacyNoiseClient {

  private static final int MAX_MESSAGE_LENGTH = 65535;
  private static final int TAG_LENGTH         = 16;

  private final HandshakeState handshake;

  private CipherStatePair ciphers;

  LegacyNoiseClient() throws NoSuchAlgorithmException {
    this.handshake = new HandshakeState(LegacyNoiseResponder.PROTOCOL_NAME, HandshakeState.INITIATOR);
    this.handshake.getLocalKeyPair().generateKeyPair();
    this.handshake.start();
  }

  /**
   * @return the next handshake message to send
   */
  byte[] writeMessage() throws ShortBufferException {
    byte[] buffer = new byte[MAX_MESSAGE_LENGTH];
    int    length = handshake.writeMessage(buffer, 0, null, 0, 0);

    if (handshake.getAction() == HandshakeState.SPLIT) {
      this.ciphers = handshake.split();
    }

    return Arrays.copyOf(buffer, length);
  }

  /**
   * @return the payload the server's handshake message carries
   */
  byte[] readMessage(byte[] message) throws ShortBufferException, BadPaddingException {
    byte[] payload = new byte[MAX_MESSAGE_LENGTH];
    int    length  = handshake.readMessage(message, 0, message.length, payload, 0);

    return Arrays.copyOf(payload, length);
  }

  boolean isEstablished() {
    return ciphers != null;
  }

  byte[] getServerStaticKey() {
    byte[] serverStatic = new byte[handshake.getRemotePublicKey().getPublicKeyLength()];
    handshake.getRemotePublicKey().getPublicKey(serverStatic, 0);

    return serverStatic;
  }

  byte[] encrypt(byte[] plaintext) throws ShortBufferException {
    byte[] ciphertext = new byte[plaintext.length + TAG_LENGTH];
    ciphers.getSender().encryptWithAd(null, plaintext, 0, ciphertext, 0, plaintext.length);

    return ciphertext;
  }

  byte[] decrypt(byte[] ciphertext) throws ShortBufferException, BadPaddingException {
    byte[] plaintext = new byte[ciphertext.length - TAG_LENGTH];
    ciphers.getReceiver().decryptWithAd(null, ciphertext, 0, plaintext, 0, ciphertext.length);

    return plaintext;
  }
}
