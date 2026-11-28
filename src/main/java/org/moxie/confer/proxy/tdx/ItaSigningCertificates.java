package org.moxie.confer.proxy.tdx;

import com.auth0.jwt.JWT;
import com.auth0.jwt.exceptions.JWTDecodeException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ItaSigningCertificates {

  private static final Logger log = LoggerFactory.getLogger(ItaSigningCertificates.class);

  static final URI      CERTS_URI     = URI.create("https://portal.trustauthority.intel.com/certs");
  static final Duration FETCH_TIMEOUT = Duration.ofSeconds(10);

  private final HttpClient   httpClient;
  private final ObjectMapper mapper;

  public ItaSigningCertificates(HttpClient httpClient, ObjectMapper mapper) {
    this.httpClient = httpClient;
    this.mapper     = mapper;
  }

  /**
   * @return the x5c entries for the token's kid exactly as published (base64 DER, leaf first)
   */
  public Optional<List<String>> getCertificateChain(String token) {
    Optional<String> kid = getKeyId(token);

    if (kid.isEmpty()) {
      return Optional.empty();
    }

    try {
      HttpResponse<byte[]> response = httpClient.send(HttpRequest.newBuilder(CERTS_URI)
                                                                 .GET()
                                                                 .timeout(FETCH_TIMEOUT)
                                                                 .header("Accept", "application/json")
                                                                 .build(),
                                                      HttpResponse.BodyHandlers.ofByteArray());

      if (response.statusCode() != 200) {
        log.warn("Omitting ITA certificate chain: JWKS fetch returned HTTP {}", response.statusCode());
        return Optional.empty();
      }

      Optional<List<String>> chain = findChain(mapper.readTree(response.body()), kid.get());

      if (chain.isEmpty()) {
        log.warn("Omitting ITA certificate chain: no chain for kid {}", kid.get());
      }

      return chain;
    } catch (IOException e) {
      log.warn("Omitting ITA certificate chain: JWKS fetch failed", e);
      return Optional.empty();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.warn("Omitting ITA certificate chain: interrupted while fetching the JWKS", e);
      return Optional.empty();
    }
  }

  private static Optional<String> getKeyId(String token) {
    if (token == null) {
      log.warn("Omitting ITA certificate chain: no token");
      return Optional.empty();
    }

    try {
      Optional<String> kid = Optional.ofNullable(JWT.decode(token).getKeyId());

      if (kid.isEmpty()) {
        log.warn("Omitting ITA certificate chain: token header has no kid");
      }

      return kid;
    } catch (JWTDecodeException e) {
      // The decode message can echo the token's header or claims, so only the fact is logged.
      log.warn("Omitting ITA certificate chain: token is not a decodable JWT");
      return Optional.empty();
    }
  }

  private static Optional<List<String>> findChain(JsonNode jwks, String kid) {
    for (JsonNode key : jwks.path("keys")) {
      if (!kid.equals(key.path("kid").textValue())) {
        continue;
      }

      JsonNode     x5c   = key.path("x5c");
      List<String> chain = new ArrayList<>(x5c.size());

      for (JsonNode certificate : x5c) {
        if (!certificate.isTextual()) {
          return Optional.empty();
        }

        chain.add(certificate.asText());
      }

      return chain.size() < 2 ? Optional.empty() : Optional.of(List.copyOf(chain));
    }

    return Optional.empty();
  }
}
