package org.moxie.confer.proxy.producers;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.moxie.confer.proxy.noise.NoiseServerKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@ApplicationScoped
public class NoiseKeyProducer {

  private static final Logger log = LoggerFactory.getLogger(NoiseKeyProducer.class);

  // Singleton and not ApplicationScoped: the keys have no public no-argument
  // constructor, so the container cannot proxy them.
  @Produces
  @Singleton
  public NoiseServerKeys produceServerKeys(ObjectMapper mapper) {
    NoiseServerKeys serverKeys = NoiseServerKeys.generate(mapper);

    log.info("Noise server keys produced");
    return serverKeys;
  }
}
