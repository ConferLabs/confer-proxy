package org.moxie.confer.proxy.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.websocket.CloseReason;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.moxie.confer.proxy.attestation.AttestationResponse;
import org.moxie.confer.proxy.attestation.AttestationService;
import org.moxie.confer.proxy.noise.HybridNoiseResponder;
import org.moxie.confer.proxy.noise.LegacyNoiseResponder;
import org.moxie.confer.proxy.noise.NoiseServerKeys;
import org.moxie.confer.proxy.producers.ObjectMapperProducer;
import org.moxie.noise.CipherStatePair;
import org.moxie.noise.HandshakeState;
import org.moxie.noise.pattern.Role;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NoiseHandshakeTest {

  private static final String PROTOCOL_PARAMETER = "noise";
  private static final String HYBRID             = "Noise_NX1mlkem_MLKEM1024+P521_AESGCM_SHA512";

  private final ObjectMapper mapper = new ObjectMapperProducer().produceObjectMapper();

  private Session                session;
  private RemoteEndpoint.Basic   remote;
  private StubAttestationService attestationService;
  private StubWebsocket          websocket;
  private String                 receivedManifest;
  private LegacyNoiseClient      legacyClient;
  private CipherStatePair        hybridCiphers;

  @BeforeEach
  void setUp() {
    session            = mock(Session.class);
    remote             = mock(RemoteEndpoint.Basic.class);
    NoiseServerKeys serverKeys = NoiseServerKeys.generate(mapper);

    attestationService = new StubAttestationService(serverKeys, mapper);
    websocket          = new StubWebsocket(serverKeys, attestationService, mapper);

    when(session.getBasicRemote()).thenReturn(remote);
    when(session.isOpen()).thenReturn(true);
  }

  @Test
  void aClientThatNamesNoProtocolHandshakesOverX25519() throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of());

    byte[] serverStatic = legacyHandshake();

    assertArrayEquals(Arrays.copyOfRange(attestationService.reportData(), 0, 32), serverStatic);
    assertArrayEquals(sha256(serverStatic), manifestDigest(LegacyNoiseResponder.PROTOCOL_NAME));
  }

  @Test
  void aClientThatNamesX25519HandshakesOverX25519() throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of(PROTOCOL_PARAMETER, List.of(LegacyNoiseResponder.PROTOCOL_NAME)));

    byte[] serverStatic = legacyHandshake();

    assertArrayEquals(Arrays.copyOfRange(attestationService.reportData(), 0, 32), serverStatic);
  }

  @ParameterizedTest
  @CsvSource({"Noise_NX1mlkem_MLKEM1024+448_AESGCM_SHA512,  1624",
              "Noise_NX1mlkem_MLKEM1024+P384_AESGCM_SHA512, 1616",
              "Noise_NX1mlkem_MLKEM1024+P521_AESGCM_SHA512, 1634"})
  void aClientThatNamesAHybridHandshakesOverIt(String protocolName, int keyLength) throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of(PROTOCOL_PARAMETER, List.of(protocolName)));

    byte[] serverStatic = hybridHandshake(protocolName);

    assertEquals(keyLength, serverStatic.length);
    assertArrayEquals(sha256(serverStatic), manifestDigest(protocolName));
  }

  @Test
  void theHybridChannelCarriesMessagesBothWays() throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of(PROTOCOL_PARAMETER, List.of(HYBRID)));

    hybridHandshake(HYBRID);

    byte[] request = "request".getBytes(StandardCharsets.UTF_8);

    for (byte[] frame : NoiseTransportFramer.encodeFrames(request)) {
      websocket.onBinary(session, ByteBuffer.wrap(hybridCiphers.getSender().encryptWithAd(null, frame)));
    }

    assertArrayEquals(request, websocket.received.getFirst());

    byte[] response = "response".getBytes(StandardCharsets.UTF_8);
    websocket.sendMessage(session, response);

    byte[] frame = hybridCiphers.getReceiver().decryptWithAd(null, lastSent());

    assertArrayEquals(response, new NoiseTransportFramer.FrameAssembler().processFrame(NoiseTransportFramer.decodeFrame(frame)));
    verify(session, never()).close(any(CloseReason.class));
  }

  @Test
  void theLegacyChannelCarriesMessagesBothWays() throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of());

    legacyHandshake();

    byte[] request = "request".getBytes(StandardCharsets.UTF_8);

    for (byte[] frame : NoiseTransportFramer.encodeFrames(request)) {
      websocket.onBinary(session, ByteBuffer.wrap(legacyClient.encrypt(frame)));
    }

    assertArrayEquals(request, websocket.received.getFirst());

    byte[] response = "response".getBytes(StandardCharsets.UTF_8);
    websocket.sendMessage(session, response);

    byte[] frame = legacyClient.decrypt(lastSent());

    assertArrayEquals(response, new NoiseTransportFramer.FrameAssembler().processFrame(NoiseTransportFramer.decodeFrame(frame)));
    verify(session, never()).close(any(CloseReason.class));
  }

  @Test
  void aHybridHandshakeMessageThatDoesNotAuthenticateIsRefused() throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of(PROTOCOL_PARAMETER, List.of(HYBRID)));

    HandshakeState initiator = HandshakeState.newBuilder(HybridNoiseResponder.getProtocol(HYBRID), Role.INITIATOR).build();

    websocket.onOpen(session);
    websocket.onBinary(session, ByteBuffer.wrap(initiator.writeMessage(new byte[0])));
    initiator.readMessage(lastSent());

    byte[] finish = initiator.writeMessage(new byte[0]);
    finish[finish.length - 1] ^= 1;
    websocket.onBinary(session, ByteBuffer.wrap(finish));

    ArgumentCaptor<CloseReason> reason = ArgumentCaptor.forClass(CloseReason.class);
    verify(session).close(reason.capture());

    assertEquals(CloseReason.CloseCodes.UNEXPECTED_CONDITION, reason.getValue().getCloseCode());
    assertEquals(0, websocket.received.size());
  }

  @Test
  void theAttestationBindsTheManifestTheClientReceives() throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of(PROTOCOL_PARAMETER, List.of(HYBRID)));

    hybridHandshake(HYBRID);

    assertArrayEquals(Arrays.copyOfRange(attestationService.reportData(), 32, 64),
                      MessageDigest.getInstance("SHA-256").digest(receivedManifest.getBytes(StandardCharsets.UTF_8)));
    assertEquals(1, mapper.readTree(receivedManifest).path("version").asInt());
  }

  @Test
  void theManifestListsEveryProtocolsKey() throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of());

    byte[] serverStatic = legacyHandshake();

    assertArrayEquals(sha256(serverStatic), manifestDigest(LegacyNoiseResponder.PROTOCOL_NAME));

    for (String protocolName : HybridNoiseResponder.PROTOCOL_NAMES) {
      assertEquals(32, manifestDigest(protocolName).length);
    }

    assertEquals(1 + HybridNoiseResponder.PROTOCOL_NAMES.size(), mapper.readTree(receivedManifest).path("keyDigests").size());
  }

  @ParameterizedTest
  @ValueSource(strings = {"Noise_XX_448_AESGCM_SHA512",
                          "Noise_NX1mlkem_MLKEM768+448_AESGCM_SHA512",
                          "Noise_NNmlkem_MLKEM1024+P521_AESGCM_SHA512",
                          "Noise_NX1mlkem_MLKEM1024 P521_AESGCM_SHA512",
                          ""})
  void aClientThatNamesAProtocolTheProxyDoesNotSpeakIsRefused(String protocolName) throws Exception {
    when(session.getRequestParameterMap()).thenReturn(Map.of(PROTOCOL_PARAMETER, List.of(protocolName)));

    websocket.onOpen(session);
    websocket.onBinary(session, ByteBuffer.wrap(new byte[56]));

    ArgumentCaptor<CloseReason> reason = ArgumentCaptor.forClass(CloseReason.class);
    verify(session, atLeastOnce()).close(reason.capture());
    verify(remote, never()).sendBinary(any(ByteBuffer.class));

    assertEquals(CloseReason.CloseCodes.CANNOT_ACCEPT, reason.getAllValues().getFirst().getCloseCode());
  }

  // Runs the initiator's side of the X25519 handshake against the websocket
  // and returns the static key the server presented.
  private byte[] legacyHandshake() throws Exception {
    this.legacyClient = new LegacyNoiseClient();

    websocket.onOpen(session);
    websocket.onBinary(session, ByteBuffer.wrap(legacyClient.writeMessage()));

    readAttestation(legacyClient.readMessage(lastSent()));

    websocket.onBinary(session, ByteBuffer.wrap(legacyClient.writeMessage()));

    assertTrue(legacyClient.isEstablished());
    verify(session, never()).close(any(CloseReason.class));

    return legacyClient.getServerStaticKey();
  }

  // Runs the initiator's side of the hybrid handshake against the websocket
  // and returns the static key the server presented.
  private byte[] hybridHandshake(String protocolName) throws Exception {
    HandshakeState initiator = HandshakeState.newBuilder(HybridNoiseResponder.getProtocol(protocolName), Role.INITIATOR).build();

    websocket.onOpen(session);
    websocket.onBinary(session, ByteBuffer.wrap(initiator.writeMessage(new byte[0])));

    readAttestation(initiator.readMessage(lastSent()));

    websocket.onBinary(session, ByteBuffer.wrap(initiator.writeMessage(new byte[0])));

    assertEquals(HandshakeState.Action.SPLIT, initiator.getAction());
    verify(session, never()).close(any(CloseReason.class));

    this.hybridCiphers = initiator.split();

    return initiator.getRemoteStaticKey().orElseThrow().serialize();
  }

  private void readAttestation(byte[] payload) throws Exception {
    JsonNode attestation = mapper.readTree(new String(payload, StandardCharsets.UTF_8));
    assertEquals("TEST", attestation.path("platform").asText());

    this.receivedManifest = attestation.path("noiseKeys").asText();
  }

  private byte[] lastSent() throws Exception {
    ArgumentCaptor<ByteBuffer> sent = ArgumentCaptor.forClass(ByteBuffer.class);
    verify(remote, atLeastOnce()).sendBinary(sent.capture());

    ByteBuffer last  = sent.getValue().duplicate();
    byte[]     bytes = new byte[last.remaining()];
    last.get(bytes);

    return bytes;
  }

  private byte[] manifestDigest(String protocolName) throws Exception {
    return Base64.getDecoder().decode(mapper.readTree(receivedManifest).path("keyDigests").path(protocolName).asText());
  }

  private static byte[] sha256(byte[] data) throws Exception {
    return MessageDigest.getInstance("SHA-256").digest(data);
  }

  private record StubAttestationResponse(String platform, String attestation, String manifest, String manifestBundle, String noiseKeys)
      implements AttestationResponse {}

  private static class StubAttestationService extends AttestationService {

    StubAttestationService(NoiseServerKeys serverKeys, ObjectMapper mapper) {
      super(serverKeys, null, mapper, null);
    }

    byte[] reportData() {
      return createReportData();
    }

    @Override
    protected AttestationResponse generateAttestation() {
      return new StubAttestationResponse(getPlatformType(), "attestation", "manifest", "bundle", serverKeys.getManifest());
    }

    @Override
    protected boolean needsRefresh(AttestationResponse attestation) {
      return attestation == null;
    }

    @Override
    public boolean isPlatformSupported() {
      return true;
    }

    @Override
    public String getPlatformType() {
      return "TEST";
    }
  }

  private static class StubWebsocket extends NoiseConnectionWebsocket {

    StubWebsocket(NoiseServerKeys serverKeys, AttestationService attestationService, ObjectMapper mapper) {
      super(serverKeys, attestationService, mapper);
    }

    private final List<byte[]> received = new ArrayList<>();

    @Override
    protected void onReceiveMessage(Session session, byte[] data) {
      received.add(data);
    }
  }
}
