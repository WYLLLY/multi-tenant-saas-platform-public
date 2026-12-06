package com.acme.saas.platform.time;

import java.time.Clock;
import org.springframework.context.annotation.*;

@org.springframework.scheduling.annotation.EnableScheduling
@Configuration(proxyBeanMethods = false)
public class TimeConfiguration {
  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
