package org.moxie.confer.proxy.attestation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.moxie.confer.proxy.config.Config;
import org.moxie.confer.proxy.noise.NoiseServerKeys;
import org.moxie.confer.proxy.tdx.QuoteGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * Abstract base class for platform-specific attestation services.
 * Handles shared functionality like caching, expiration, and public key extraction.
 * Subclasses implement platform-specific quote generation and attestation verification.
 */
public abstract class AttestationService {

  private static final Logger log = LoggerFactory.getLogger(AttestationService.class);

  private static final int REPORT_DATA_LENGTH = 64;

  protected final NoiseServerKeys serverKeys;
  protected final HttpClient      httpClient;
  protected final ObjectMapper    mapper;
  protected final Config          config;

  private AttestationResponse cachedAttestation;

  protected AttestationService(NoiseServerKeys serverKeys, HttpClient httpClient, ObjectMapper mapper, Config config) {
    this.serverKeys = serverKeys;
    this.httpClient = httpClient;
    this.mapper     = mapper;
    this.config     = config;
  }

  /**
   * Get a signed attestation response from the attestation service.
   * Uses cached response if available and not expired, otherwise generates a new one.
   *
   * @return Attestation response containing JWT token
   */
  public synchronized AttestationResponse getSignedAttestation() throws AttestationException {
    if (!needsRefresh(cachedAttestation)) {
      log.debug("Using cached {} attestation", getPlatformType());
      return cachedAttestation;
    }

    log.info("Generating new {} attestation", getPlatformType());
    cachedAttestation = generateAttestation();
    return cachedAttestation;
  }

  /**
   * Check if the cached attestation needs to be refreshed.
   * Platform-specific implementations define what "needs refresh" means.
   *
   * @param attestation Cached attestation response
   * @return true if attestation should be regenerated
   */
  protected abstract boolean needsRefresh(AttestationResponse attestation);

  /**
   * Generate a new attestation response.
   *
   * @return Attestation response containing JWT token
   */
  protected abstract AttestationResponse generateAttestation() throws AttestationException;

  /**
   * Check if the current platform supports this attestation type.
   *
   * @return true if the TEE is available and supported
   */
  public abstract boolean isPlatformSupported();

  /**
   * Get the platform type identifier for this attestation service.
   *
   * @return Platform identifier (e.g., "TDX", "SEV-SNP")
   */
  public abstract String getPlatformType();

  /**
   * Create the 64-byte report data that binds the attestation to the server's
   * Noise keys:
   *
   *   bytes  0-31: the X25519 public key, read by clients that predate the manifest
   *   bytes 32-63: SHA-256 of the Noise key manifest
   *
   * Clients in the field read these positions, so the layout is fixed. A new
   * key is a new manifest entry.
   *
   * @return 64-byte report data
   */
  protected byte[] createReportData() {
    try {
      byte[] reportData     = new byte[REPORT_DATA_LENGTH];
      byte[] x25519Key      = serverKeys.getLegacyPublicKey();
      byte[] manifestDigest = MessageDigest.getInstance("SHA-256").digest(serverKeys.getManifest().getBytes(StandardCharsets.UTF_8));

      System.arraycopy(x25519Key,      0, reportData, 0,                x25519Key.length);
      System.arraycopy(manifestDigest, 0, reportData, x25519Key.length, manifestDigest.length);

      return reportData;
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError("SHA-256 algorithm not available", e);
    }
  }

  /**
   * Get attestation data by generating a quote using the TSM interface.
   *
   * @param reportData 64 bytes for the quote to attest to
   * @return Attestation data containing the quote
   * @throws AttestationException if quote generation fails
   */
  protected AttestationData getAttestationData(byte[] reportData) throws AttestationException {
    try {
      Objects.requireNonNull(reportData, "Report data cannot be null");

      QuoteGenerator quoteGenerator = new QuoteGenerator(reportData);
      byte[]         quote          = quoteGenerator.generateQuote();

      return new AttestationData(quote);
    } catch (IOException e) {
      throw new AttestationException(e);
    }
  }

  /**
   * Data holder for an attestation quote.
   */
  public record AttestationData(byte[] quote) {
    public String getBase64Quote() {
      return new String(java.util.Base64.getEncoder().encode(quote));
    }
  }
}
