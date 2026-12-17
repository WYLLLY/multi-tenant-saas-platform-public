package com.acme.saas.mail;

import com.zaxxer.hikari.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.mail.MailSender;
import org.springframework.scheduling.annotation.*;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
    name = "app.mail.worker-enabled",
    havingValue = "true",
    matchIfMissing = true)
public class MailConfiguration {
  /** Separate pool stays internal: it cannot replace Boot's app_web DataSource bean. */
  @Bean(destroyMethod = "close")
  DeliveryLoop deliveryLoop(
      MailSender sender,
      @Value("${spring.datasource.url}") String url,
      @Value("${app.mail.password}") String password,
      @Value("${app.mail.key}") String key,
      @Value("${app.mail.key-id}") String keyId,
      @Value("${app.mail.from}") String from) {
    var config = new HikariConfig();
    config.setJdbcUrl(url);
    config.setUsername("app_mailer");
    config.setPassword(password);
    config.setConnectionInitSql("SET statement_timeout = '10s'; SET lock_timeout = '2s'");
    config.setMaximumPoolSize(2);
    config.setConnectionTimeout(2000);
    config.setPoolName("email-delivery");
    var pool = new HikariDataSource(config);
    return new DeliveryLoop(pool, new OutboxWorker(pool, sender, key, keyId, from));
  }

  static final class DeliveryLoop implements AutoCloseable {
    private final HikariDataSource pool;
    private final OutboxWorker worker;

    DeliveryLoop(HikariDataSource pool, OutboxWorker worker) {
      this.pool = pool;
      this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${app.mail.poll-ms:2000}")
    public void poll() {
      try {
        for (int i = 0; i < 10 && worker.processOne(); i++) {}
      } catch (org.springframework.dao.DataAccessException failure) {
        org.slf4j.LoggerFactory.getLogger(DeliveryLoop.class)
            .warn("email.delivery database unavailable");
      }
    }

    @Scheduled(fixedDelayString = "${app.mail.cleanup-ms:10000}")
    public void maintain() {
      try {
        worker.maintain();
      } catch (org.springframework.dao.DataAccessException failure) {
        org.slf4j.LoggerFactory.getLogger(DeliveryLoop.class)
            .warn("email.maintenance database unavailable");
      }
    }

    public void close() {
      pool.close();
    }
  }
}
