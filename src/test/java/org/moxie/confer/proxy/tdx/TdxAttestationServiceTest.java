package org.moxie.confer.proxy.tdx;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.moxie.confer.proxy.config.Config;
import org.moxie.confer.proxy.config.ManifestInfo;
import org.moxie.confer.proxy.producers.ObjectMapperProducer;

import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TdxAttestationServiceTest {

  private static final String ITA_URL    = "https://api.trustauthority.intel.com";
  private static final URI    ATTEST_URI = URI.create(ITA_URL + "/appraisal/v1/attest");

  private final ObjectMapper mapper = new ObjectMapperProducer().produceObjectMapper();

  private ItaPortalStub         portal;
  private TdxAttestationService service;
  private String                token;

  @BeforeEach
  void setUp() throws Exception {
    Config  config  = mock(Config.class);
    KeyPair keyPair = KeyPairGenerator.getInstance("X25519").generateKeyPair();

    when(config.getItaUrl()).thenReturn(ITA_URL);
    when(config.getItaApiKey()).thenReturn("test-api-key");

    portal  = new ItaPortalStub();
    token   = ItaPortalStub.token(ItaPortalStub.CURRENT_KID);
    service = new TdxAttestationService(keyPair,
                                        portal.httpClient(),
                                        mapper,
                                        config,
                                        new ManifestInfo("{\"imageVersion\":\"test\"}", "{\"bundle\":\"test\"}"),
                                        new ItaSigningCertificates(portal.httpClient(), mapper))
    {
      @Override
      protected AttestationData getAttestationData(byte[] publicKey) {
        return new AttestationData(new byte[] {1, 2, 3}, publicKey);
      }
    };

    portal.respond(ATTEST_URI, 200, mapper.writeValueAsString(new TokenResponse(token)));
  }

  @Test
  void attachesTheSigningChainToTheAttestation() throws Exception {
    portal.servingIntel();

    JsonNode json = mapper.readTree(mapper.writeValueAsString(service.getSignedAttestation()));

    assertEquals(token, json.path("attestation").asText());
    assertEquals(ItaPortalStub.x5c(ItaPortalStub.CURRENT_KID), strings(json.path("itaCertificateChain")));
  }

  @Test
  void fetchesTheJwksOncePerTokenNotPerAttestation() throws Exception {
    portal.servingIntel();

    service.getSignedAttestation();
    service.getSignedAttestation();

    assertEquals(1, portal.requests(ATTEST_URI));
    assertEquals(1, portal.requests(ItaPortalStub.CERTS_URI));
  }

  @Test
  void sendsTheTokenWithoutAChainWhenTheJwksIsUnavailable() throws Exception {
    portal.fail(ItaPortalStub.CERTS_URI);

    JsonNode json = mapper.readTree(mapper.writeValueAsString(service.getSignedAttestation()));

    assertEquals(token, json.path("attestation").asText());
    assertFalse(json.has("itaCertificateChain"));
  }

  private static List<String> strings(JsonNode array) {
    List<String> values = new ArrayList<>();
    array.forEach(value -> values.add(value.textValue()));
    return values;
  }

  private record TokenResponse(String token) {
  }
}
