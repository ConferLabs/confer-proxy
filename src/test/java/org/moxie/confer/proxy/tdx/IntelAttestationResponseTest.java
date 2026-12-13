package org.moxie.confer.proxy.tdx;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.moxie.confer.proxy.producers.ObjectMapperProducer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IntelAttestationResponseTest {

  private final ObjectMapper mapper = new ObjectMapperProducer().produceObjectMapper();

  @Test
  void serializesTheChainAsAStringArray() throws Exception {
    JsonNode json = serialize(new IntelAttestationResponse("token", "manifest", "bundle", "keys", List.of("leaf", "intermediate", "root")));

    assertEquals(Set.of("platform", "attestation", "manifest", "manifestBundle", "noiseKeys", "itaCertificateChain"), fieldNames(json));
    assertEquals("TDX", json.path("platform").asText());
    assertEquals("token", json.path("attestation").asText());
    assertEquals(List.of("leaf", "intermediate", "root"), strings(json.path("itaCertificateChain")));
  }

  @Test
  void omitsTheFieldWithoutAChain() throws Exception {
    assertEquals(Set.of("platform", "attestation", "manifest", "manifestBundle", "noiseKeys"),
                 fieldNames(serialize(new IntelAttestationResponse("token", "manifest", "bundle", "keys", null))));
    assertEquals(Set.of("platform", "attestation", "manifest", "manifestBundle", "noiseKeys"),
                 fieldNames(serialize(new IntelAttestationResponse("token", "manifest", "bundle", "keys", List.of()))));
  }

  private JsonNode serialize(IntelAttestationResponse response) throws Exception {
    return mapper.readTree(mapper.writeValueAsString(response));
  }

  private static Set<String> fieldNames(JsonNode json) {
    Set<String> names = new HashSet<>();
    json.fieldNames().forEachRemaining(names::add);
    return names;
  }

  private static List<String> strings(JsonNode array) {
    List<String> values = new ArrayList<>();
    array.forEach(value -> values.add(value.textValue()));
    return values;
  }
}
