package org.moxie.confer.proxy.tdx;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.moxie.confer.proxy.attestation.AttestationResponse;

import java.util.List;

public class IntelAttestationResponse implements AttestationResponse {
  private final String       attestation;
  private final String       manifest;
  private final String       manifestBundle;
  private final String       noiseKeys;
  private final List<String> itaCertificateChain;

  /**
   * @param itaCertificateChain the token's signing certificate chain, or null to omit the field
   */
  public IntelAttestationResponse(String attestation, String manifest, String manifestBundle, String noiseKeys, List<String> itaCertificateChain) {
    this.attestation         = attestation;
    this.manifest            = manifest;
    this.manifestBundle      = manifestBundle;
    this.noiseKeys           = noiseKeys;
    this.itaCertificateChain = itaCertificateChain;
  }

  @Override
  @JsonProperty("platform")
  public String platform() {
    return "TDX";
  }

  @Override
  @JsonProperty("attestation")
  public String attestation() {
    return attestation;
  }

  @Override
  @JsonProperty("manifest")
  public String manifest() {
    return manifest;
  }

  @Override
  @JsonProperty("manifestBundle")
  public String manifestBundle() {
    return manifestBundle;
  }

  @Override
  @JsonProperty("noiseKeys")
  public String noiseKeys() {
    return noiseKeys;
  }

  @JsonProperty("itaCertificateChain")
  @JsonInclude(JsonInclude.Include.NON_EMPTY)
  public List<String> itaCertificateChain() {
    return itaCertificateChain;
  }
}
