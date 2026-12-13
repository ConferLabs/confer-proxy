package org.moxie.confer.proxy.noise;

import com.southernstorm.noise.protocol.CipherState;
import com.southernstorm.noise.protocol.CipherStatePair;
import com.southernstorm.noise.protocol.HandshakeState;

import javax.crypto.BadPaddingException;
import javax.crypto.ShortBufferException;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Optional;

/**
 * The handshake spoken by clients that predate the hybrid one: XX over
 * X25519.
 */
public class LegacyNoiseResponder implements NoiseResponder {

  public static final String PROTOCOL_NAME = "Noise_XX_25519_AESGCM_SHA256";

  private static final int MAX_MESSAGE_LENGTH = 65535;
  private static final int TAG_LENGTH         = 16;

  private final HandshakeState handshake;

  private CipherState sender;
  private CipherState receiver;

  /**
   * @param staticPrivateKey the proxy's raw X25519 private key
   */
  public LegacyNoiseResponder(byte[] staticPrivateKey) {
    try {
      this.handshake = new HandshakeState(PROTOCOL_NAME, HandshakeState.RESPONDER);
      this.handshake.getLocalKeyPair().setPrivateKey(staticPrivateKey, 0);
      this.handshake.start();
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError(PROTOCOL_NAME + " not available", e);
    }
  }

  @Override
  public Optional<byte[]> readHandshakeMessage(byte[] message, byte[] payload) throws NoiseException {
    try {
      handshake.readMessage(message, 0, message.length, new byte[message.length], 0);

      Optional<byte[]> reply = Optional.empty();

      if (handshake.getAction() == HandshakeState.WRITE_MESSAGE) {
        byte[] packet = new byte[MAX_MESSAGE_LENGTH];
        int    length = handshake.writeMessage(packet, 0, payload, 0, payload.length);

        reply = Optional.of(Arrays.copyOf(packet, length));
      }

      if (handshake.getAction() == HandshakeState.SPLIT) {
        CipherStatePair pair = handshake.split();

        this.sender   = pair.getSender();
        this.receiver = pair.getReceiver();
        this.handshake.destroy();
      }

      return reply;
    } catch (ShortBufferException | BadPaddingException e) {
      throw new NoiseException(e);
    }
  }

  @Override
  public boolean isEstablished() {
    return sender != null;
  }

  @Override
  public byte[] encrypt(byte[] plaintext) {
    try {
      byte[] ciphertext = new byte[plaintext.length + TAG_LENGTH];
      int    length     = sender.encryptWithAd(null, plaintext, 0, ciphertext, 0, plaintext.length);

      return Arrays.copyOf(ciphertext, length);
    } catch (ShortBufferException e) {
      throw new AssertionError(e);
    }
  }

  @Override
  public byte[] decrypt(byte[] ciphertext) throws NoiseException {
    try {
      byte[] plaintext = new byte[ciphertext.length];
      int    length    = receiver.decryptWithAd(null, ciphertext, 0, plaintext, 0, ciphertext.length);

      return Arrays.copyOf(plaintext, length);
    } catch (ShortBufferException | BadPaddingException e) {
      throw new NoiseException(e);
    }
  }
}
