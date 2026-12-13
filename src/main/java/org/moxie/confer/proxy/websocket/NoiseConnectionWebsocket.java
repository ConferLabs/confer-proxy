package org.moxie.confer.proxy.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import confer.NoiseTransport.NoiseTransportFrame;
import jakarta.websocket.*;
import org.moxie.confer.proxy.attestation.AttestationException;
import org.moxie.confer.proxy.attestation.AttestationService;
import org.moxie.confer.proxy.noise.NoiseException;
import org.moxie.confer.proxy.noise.NoiseResponder;
import org.moxie.confer.proxy.noise.NoiseServerKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

public abstract class NoiseConnectionWebsocket {

  private static final Logger log = LoggerFactory.getLogger(NoiseConnectionWebsocket.class);
  
  private static final int MAX_NOISE_MESSAGE_SIZE     = 65535;
  private static final int MAX_HANDSHAKE_MESSAGE_SIZE =  4096;

  private static final String PROTOCOL_PARAMETER = "noise";

  private final NoiseServerKeys                     serverKeys;
  private final AttestationService                  attestationService;
  private final ObjectMapper                        mapper;
  private final NoiseTransportFramer.FrameAssembler frameAssembler;
  private final ReentrantLock                       sendLock;

  private NoiseResponder responder;
  private boolean        serverPayloadSent;

  private enum Phase {HANDSHAKE, ESTABLISHED, FAILED};
  private volatile Phase phase = Phase.HANDSHAKE;

  protected NoiseConnectionWebsocket(NoiseServerKeys serverKeys, AttestationService attestationService, ObjectMapper mapper)
  {
    this.serverKeys         = serverKeys;
    this.attestationService = attestationService;
    this.mapper             = mapper;
    this.frameAssembler     = new NoiseTransportFramer.FrameAssembler();
    this.sendLock           = new ReentrantLock();
  }

  @OnOpen
  public void onOpen(Session session) {
    log.info("WebSocket connection opened: {}", session.getId());

    Optional<NoiseResponder> responder = serverKeys.createResponder(requestedProtocol(session));

    if (responder.isEmpty()) {
      log.warn("Unsupported Noise protocol requested: {}", session.getId());
      phase = Phase.FAILED;
      closeQuiet(session, CloseReason.CloseCodes.CANNOT_ACCEPT, "Unsupported Noise protocol");
      return;
    }

    this.responder         = responder.get();
    this.serverPayloadSent = false;
  }

  // Clients name the handshake they will speak in the connection URL. Those
  // that predate the parameter name none.
  private static Optional<String> requestedProtocol(Session session) {
    List<String> requested = session.getRequestParameterMap().get(PROTOCOL_PARAMETER);

    if (requested == null || requested.isEmpty()) {
      return Optional.empty();
    }

    return Optional.of(requested.getFirst());
  }

  @OnClose
  public void onClose(Session session, CloseReason closeReason) {
    log.info("WebSocket connection closed: {} - Code: {}, Reason: {}",
             session.getId(), closeReason.getCloseCode(), closeReason.getReasonPhrase());
  }

  @OnError
  public void onError(Session session, Throwable throwable) {
    log.error("WebSocket error for session: {}", session.getId(), throwable);
  }

  @OnMessage
  public void onBinary(Session session, ByteBuffer message) {
    if (message.remaining() > MAX_NOISE_MESSAGE_SIZE) {
      log.warn("Message too large: {}", message.remaining());
      closeQuiet(session, CloseReason.CloseCodes.CANNOT_ACCEPT, "Message too large");
      return;
    }

    switch (phase) {
      case FAILED:
        closeQuiet(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Failed");
        return;
      case HANDSHAKE:
        handleReceiveHandshakeMessage(session, message);
        return;
      case ESTABLISHED:
        handleReceiveEncryptedMessage(session, message);
        return;
    }
  }

  private void handleReceiveHandshakeMessage(Session session, ByteBuffer message) {
    if (message.remaining() > MAX_HANDSHAKE_MESSAGE_SIZE) {
      phase = Phase.FAILED;
      closeQuiet(session, CloseReason.CloseCodes.CANNOT_ACCEPT, "Handshake message too large");
      return;
    }
    
    try {
      byte[] in = new byte[message.remaining()];
      message.get(in);

      // Serialize attestation response as JSON: {"platform": "TDX", "attestation": "..."}
      byte[]           payload = (!serverPayloadSent) ? mapper.writeValueAsString(attestationService.getSignedAttestation()).getBytes() : new byte[0];
      Optional<byte[]> reply   = responder.readHandshakeMessage(in, payload);

      if (reply.isPresent()) {
        serverPayloadSent = true;
        session.getBasicRemote().sendBinary(ByteBuffer.wrap(reply.get()));
      }

      if (responder.isEstablished()) {
        this.phase = Phase.ESTABLISHED;
        log.info("We are established");
      }
    } catch (NoiseException | AttestationException | IOException e) {
      log.warn("Handshake failed", e);
      closeQuiet(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Handshake failed");
      this.phase = Phase.FAILED;
    }
  }

  private void handleReceiveEncryptedMessage(Session session, ByteBuffer message) {
    if (phase != Phase.ESTABLISHED || responder == null) {
      log.warn("Receive encrypted message in unexpected state");
      this.phase = Phase.FAILED;
      closeQuiet(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Received message in unexpected state");
      return;
    }

    try {
      byte[] ciphertext = new byte[message.remaining()];
      message.get(ciphertext);

      // 1. Transport layer: decrypt
      byte[] frameBytes = responder.decrypt(ciphertext);

      // 2. Framing layer: decode and assemble
      NoiseTransportFrame frame = NoiseTransportFramer.decodeFrame(frameBytes);
      byte[] completeMessage = frameAssembler.processFrame(frame);

      // 3. Application layer: handle complete message (only when all frames received)
      if (completeMessage != null) {
        onReceiveMessage(session, completeMessage);
      }
    } catch (NoiseException e) {
      log.warn("Decryption failed", e);
      this.phase = Phase.FAILED;
      closeQuiet(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Decryption failed");
    } catch (com.google.protobuf.InvalidProtocolBufferException e) {
      log.warn("Failed to decode frame", e);
      this.phase = Phase.FAILED;
      closeQuiet(session, CloseReason.CloseCodes.UNEXPECTED_CONDITION, "Frame decode failed");
    }
  }

  protected abstract void onReceiveMessage(Session session, byte[] data);

  protected void sendMessage(Session session, byte[] data) throws IOException {
    sendLock.lock();
    try {
      // 1. Framing layer: split into frames
      List<byte[]> frames = NoiseTransportFramer.encodeFrames(data);

      // 2. Transport layer: encrypt and send each frame
      for (byte[] frame : frames) {
        session.getBasicRemote().sendBinary(ByteBuffer.wrap(responder.encrypt(frame)));
      }
    } catch (IllegalStateException e) {
      if (session.isOpen()) {
        throw e;
      }
      throw new ClientDisconnectedException();
    } catch (IOException e) {
      log.warn("Failed to send encrypted message", e);
      phase = Phase.FAILED;
      closeQuiet(
          session,
          CloseReason.CloseCodes.UNEXPECTED_CONDITION,
          "Encrypted send failed");
      throw e;
    } finally {
      sendLock.unlock();
    }
  }

  protected static void closeQuiet(Session s, CloseReason.CloseCode code, String msg) {
    try {
      if (s.isOpen()) s.close(new CloseReason(code, msg));
    } catch (Exception ignore) {
      log.warn("Failed to close session", ignore);
    }
  }

}
