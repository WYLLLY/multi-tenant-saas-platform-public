package com.acme.saas.platform.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods = false)
@Profile("production")
public class ProductionConfiguration {
  public ProductionConfiguration(@Value("${app.public-origin}") String origin) {
    if (!"https".equals(java.net.URI.create(origin).getScheme()))
      throw new IllegalStateException("Production requires an HTTPS public origin");
  }
}
