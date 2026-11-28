package org.moxie.confer.proxy.tdx;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A mocked {@link HttpClient} that answers requests by URI, serving Intel's published JWKS from
 * test resources, and counts how often each URI is requested.
 */
class ItaPortalStub {

  static final URI CERTS_URI = ItaSigningCertificates.CERTS_URI;

  static final String CURRENT_KID = "5ac4e2f5e5cc7cea60de47678d7a983f361cbf2940d27d861d1196e95dae4e5f50ecbe2381817bc45926dba539de7b93.PS384";
  static final String UNKNOWN_KID = "9612356c8d9127af5730cc86520c4065917a73000d96f6b2fdb0cb4671882356cd034431be584fa83d5f17ad783e2a62.PS384";

  @FunctionalInterface
  interface Responder {
    HttpResponse<Object> respond() throws IOException, InterruptedException;
  }

  private final HttpClient              httpClient = mock(HttpClient.class);
  private final Map<URI, Responder>     responders = new ConcurrentHashMap<>();
  private final Map<URI, AtomicInteger> requests   = new ConcurrentHashMap<>();

  ItaPortalStub() throws IOException, InterruptedException {
    when(httpClient.send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
      HttpRequest request   = invocation.getArgument(0);
      Responder   responder = responders.get(request.uri());

      requests.computeIfAbsent(request.uri(), uri -> new AtomicInteger()).incrementAndGet();

      if (responder == null) {
        throw new AssertionError("Unexpected request to " + request.uri());
      }

      return responder.respond();
    });
  }

  ItaPortalStub servingIntel() throws IOException {
    respond(CERTS_URI, 200, fixture("certs.json"));
    return this;
  }

  void respond(URI uri, int status, Object body) {
    HttpResponse<Object> response = response(status, body);
    respondWith(uri, () -> response);
  }

  void fail(URI uri) {
    respondWith(uri, () -> {
      throw new IOException("Simulated network failure");
    });
  }

  void respondWith(URI uri, Responder responder) {
    responders.put(uri, responder);
  }

  int requests(URI uri) {
    AtomicInteger count = requests.get(uri);
    return count == null ? 0 : count.get();
  }

  HttpClient httpClient() {
    return httpClient;
  }

  @SuppressWarnings("unchecked")
  static HttpResponse<Object> response(int status, Object body) {
    HttpResponse<Object> response = mock(HttpResponse.class);

    when(response.statusCode()).thenReturn(status);
    when(response.body()).thenReturn(body);

    return response;
  }

  static byte[] fixture(String name) throws IOException {
    try (InputStream input = ItaPortalStub.class.getResourceAsStream("/ita/" + name)) {
      if (input == null) {
        throw new IOException("Missing ITA fixture: " + name);
      }

      return input.readAllBytes();
    }
  }

  /**
   * @return the x5c of {@code kid} in the JWKS fixture, exactly as published
   */
  static List<String> x5c(String kid) throws IOException {
    for (JsonNode key : new ObjectMapper().readTree(fixture("certs.json")).path("keys")) {
      if (kid.equals(key.path("kid").asText())) {
        List<String> chain = new ArrayList<>();
        key.path("x5c").forEach(certificate -> chain.add(certificate.asText()));
        return chain;
      }
    }

    throw new IOException("No key " + kid + " in certs.json");
  }

  /**
   * An unsigned JWT with the given kid (none if null); only the header matters for the chain lookup.
   */
  static String token(String kid) {
    Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
    String         header  = kid == null ? "{\"alg\":\"PS384\",\"typ\":\"JWT\"}"
                                         : "{\"alg\":\"PS384\",\"kid\":\"" + kid + "\",\"typ\":\"JWT\"}";
    String         claims  = "{\"iss\":\"https://portal.trustauthority.intel.com\",\"exp\":4102444800}";

    return encoder.encodeToString(header.getBytes(StandardCharsets.UTF_8)) + "." +
           encoder.encodeToString(claims.getBytes(StandardCharsets.UTF_8)) + "." +
           encoder.encodeToString(new byte[384]);
  }
}
