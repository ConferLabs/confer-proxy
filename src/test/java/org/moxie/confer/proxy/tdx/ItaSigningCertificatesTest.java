package org.moxie.confer.proxy.tdx;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItaSigningCertificatesTest {

  private ItaPortalStub          portal;
  private ItaSigningCertificates certificates;

  @BeforeEach
  void setUp() throws Exception {
    portal       = new ItaPortalStub();
    certificates = new ItaSigningCertificates(portal.httpClient(), new ObjectMapper());
  }

  @Test
  void returnsThePublishedChainForTheTokensKid() throws Exception {
    portal.servingIntel();

    assertEquals(Optional.of(ItaPortalStub.x5c(ItaPortalStub.CURRENT_KID)),
                 certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.CURRENT_KID)));
  }

  @Test
  void isEmptyForAnUnknownKid() throws Exception {
    portal.servingIntel();

    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.UNKNOWN_KID)).isEmpty());
  }

  @Test
  void isEmptyWithoutFetchingForAnUndecodableTokenOrMissingKid() throws Exception {
    portal.servingIntel();

    assertTrue(certificates.getCertificateChain(null).isEmpty());
    assertTrue(certificates.getCertificateChain("not.a.jwt").isEmpty());
    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(null)).isEmpty());
    assertEquals(0, portal.requests(ItaPortalStub.CERTS_URI));
  }

  @Test
  void isEmptyWhenTheFetchFailsOrReturnsAnError() {
    portal.fail(ItaPortalStub.CERTS_URI);
    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.CURRENT_KID)).isEmpty());

    portal.respond(ItaPortalStub.CERTS_URI, 503, new byte[0]);
    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.CURRENT_KID)).isEmpty());
  }

  @Test
  void isEmptyForMalformedOrIncompleteJwks() {
    portal.respond(ItaPortalStub.CERTS_URI, 200, "not json".getBytes(StandardCharsets.UTF_8));
    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.CURRENT_KID)).isEmpty());

    portal.respond(ItaPortalStub.CERTS_URI, 200, jwks("\"x5c\":[\"leaf-only\"]"));
    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.CURRENT_KID)).isEmpty());

    portal.respond(ItaPortalStub.CERTS_URI, 200, jwks("\"x5c\":[\"leaf\",7]"));
    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.CURRENT_KID)).isEmpty());

    portal.respond(ItaPortalStub.CERTS_URI, 200, jwks("\"n\":\"AQAB\""));
    assertTrue(certificates.getCertificateChain(ItaPortalStub.token(ItaPortalStub.CURRENT_KID)).isEmpty());
  }

  private static byte[] jwks(String keyFields) {
    return ("{\"keys\":[{\"kid\":\"" + ItaPortalStub.CURRENT_KID + "\"," + keyFields + "}]}").getBytes(StandardCharsets.UTF_8);
  }
}
