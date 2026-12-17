package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.mail.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.*;
import org.springframework.test.context.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class OutboxWorkerTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Autowired JdbcTemplate jdbc;
  @Autowired EmailService emails;
  @Autowired PlatformTransactionManager manager;
  final DriverManagerDataSource mailer =
      new DriverManagerDataSource(
          PostgresFixture.POSTGRES.getJdbcUrl(), "app_mailer", "disposable-mailer-test-only");
  final DriverManagerDataSource admin =
      new DriverManagerDataSource(
          PostgresFixture.POSTGRES.getJdbcUrl(), "app_migrator", PostgresFixture.MIGRATOR_PASSWORD);

  JdbcTemplate admin() {
    return new JdbcTemplate(admin);
  }

  JdbcTemplate queue() {
    return new JdbcTemplate(mailer);
  }

  @BeforeEach
  void clear() {
    admin().update("delete from delivery.email_outbox");
  }

  UUID enqueue() {
    UUID ref = UUID.randomUUID();
    new TransactionTemplate(manager)
        .executeWithoutResult(
            s ->
                emails.enqueue(
                    ref,
                    UUID.randomUUID(),
                    Instant.now().plusSeconds(3600),
                    "test@example.test",
                    "Test",
                    "Secret token"));
    return ref;
  }

  OutboxWorker worker(MailSender sender) {
    return new OutboxWorker(mailer, sender, "22".repeat(32), "test-v1", "noreply@example.test");
  }

  @Test
  void claimSendsOutsideTransactionAndErasesPayload() {
    UUID ref = enqueue();
    AtomicInteger sent = new AtomicInteger();
    var worker =
        worker(
            messages -> {
              assertThat(
                      org.springframework.transaction.support.TransactionSynchronizationManager
                          .isActualTransactionActive())
                  .isFalse();
              assertThat(
                      queue()
                          .queryForObject(
                              "select state from delivery.email_outbox where reference_id=?",
                              String.class,
                              ref))
                  .isEqualTo("PROCESSING");
              assertThat(messages[0].getText()).isEqualTo("Secret token");
              sent.incrementAndGet();
            });
    assertThat(worker.processOne()).isTrue();
    assertThat(sent).hasValue(1);
    assertThat(
            queue()
                .queryForObject(
                    "select state='SENT' and payload is null and nonce is null from delivery.email_outbox where reference_id=?",
                    Boolean.class,
                    ref))
        .isTrue();
    assertThat(worker.processOne()).isFalse();
  }

  @Test
  void transientFailureIsDurableAndSixthAttemptIsTerminal() {
    UUID ref = enqueue();
    var worker =
        worker(
            messages -> {
              throw new MailSendException("transient test failure");
            });
    for (int i = 1; i <= 6; i++) {
      assertThat(worker.processOne()).isTrue();
      assertThat(
              queue()
                  .queryForObject(
                      "select attempts from delivery.email_outbox where reference_id=?",
                      Integer.class,
                      ref))
          .isEqualTo(i);
      if (i < 6) {
        assertThat(
                queue()
                    .queryForObject(
                        "select state='PENDING' and next_attempt_at>clock_timestamp() and payload is not null from delivery.email_outbox where reference_id=?",
                        Boolean.class,
                        ref))
            .isTrue();
        admin()
            .update(
                "update delivery.email_outbox set next_attempt_at=clock_timestamp()-interval '1 second' where reference_id=?",
                ref);
      }
    }
    assertThat(
            queue()
                .queryForObject(
                    "select state='FAILED' and payload is null from delivery.email_outbox where reference_id=?",
                    Boolean.class,
                    ref))
        .isTrue();
  }

  @Test
  void finalizationUsesOneExpiryDecisionForStateAndAllPayloadFields() {
    UUID ref = enqueue();
    String schema = "outbox_clock_" + UUID.randomUUID().toString().replace("-", "");
    admin().execute("create schema " + schema);
    try {
      admin().execute("create sequence " + schema + ".samples");
      admin()
          .execute(
              """
          create function %s.clock_timestamp() returns timestamptz language plpgsql volatile
          security definer set search_path=pg_catalog as $$
          begin
            if current_query() like '%%next_attempt_at=%%'
              and nextval('%s.samples') > 1 then
              return statement_timestamp() + interval '2 hours';
            end if;
            return statement_timestamp();
          end
          $$
          """
                  .formatted(schema, schema));
      admin().execute("grant usage on schema " + schema + " to app_mailer");
      var timedMailer =
          new DriverManagerDataSource(
              PostgresFixture.POSTGRES.getJdbcUrl()
                  + (PostgresFixture.POSTGRES.getJdbcUrl().contains("?") ? "&" : "?")
                  + "options=-csearch_path%3D"
                  + schema
                  + "%2Cpg_catalog",
              "app_mailer",
              "disposable-mailer-test-only");
      var worker =
          new OutboxWorker(
              timedMailer,
              messages -> {
                throw new MailSendException("retryable SMTP result");
              },
              "22".repeat(32),
              "test-v1",
              "noreply@example.test");
      assertThat(worker.processOne()).isTrue();
      assertThat(
              queue()
                  .queryForObject(
                      """
                      select state='PENDING' and payload is not null and nonce is not null
                        and key_id is not null and lease_id is null and lease_until is null
                      from delivery.email_outbox where reference_id=?
                      """,
                      Boolean.class,
                      ref))
          .isTrue();
    } finally {
      admin().execute("drop schema " + schema + " cascade");
    }
  }

  @Test
  void retryableSmtpFailureAfterExpiryClearsLeaseAndPayload() {
    UUID ref = enqueue();
    var worker =
        worker(
            messages -> {
              admin()
                  .update(
                      "update delivery.email_outbox set created_at=clock_timestamp()-interval '2 seconds',expires_at=clock_timestamp()-interval '1 second' where reference_id=?",
                      ref);
              throw new MailSendException("retryable SMTP result");
            });
    assertThat(worker.processOne()).isTrue();
    assertThat(
            queue()
                .queryForObject(
                    """
                    select state='EXPIRED' and payload is null and nonce is null and key_id is null
                      and lease_id is null and lease_until is null
                    from delivery.email_outbox where reference_id=?
                    """,
                    Boolean.class,
                    ref))
        .isTrue();
  }

  @Test
  void readyMessageIsSentWhileExpiredRowIsLocked() throws Exception {
    UUID expired = enqueue();
    admin()
        .update(
            "update delivery.email_outbox set created_at=clock_timestamp()-interval '2 hours',expires_at=clock_timestamp()-interval '1 hour' where reference_id=?",
            expired);
    enqueue();
    var sent = new AtomicInteger();
    try (Connection blocker = admin.getConnection()) {
      blocker.setAutoCommit(false);
      try (PreparedStatement query =
          blocker.prepareStatement(
              "select id from delivery.email_outbox where reference_id=? for update")) {
        query.setObject(1, expired);
        try (ResultSet result = query.executeQuery()) {
          assertThat(result.next()).isTrue();
        }
      }
      var boundedMailer =
          new DriverManagerDataSource(
              PostgresFixture.POSTGRES.getJdbcUrl(), "app_mailer", "disposable-mailer-test-only");
      var options = new Properties();
      options.setProperty("options", "-c lock_timeout=250ms");
      boundedMailer.setConnectionProperties(options);
      assertThat(
              new OutboxWorker(
                      boundedMailer,
                      messages -> sent.incrementAndGet(),
                      "22".repeat(32),
                      "test-v1",
                      "noreply@example.test")
                  .processOne())
          .isTrue();
      assertThat(sent).hasValue(1);
      blocker.rollback();
    }
  }

  @Test
  void expiredOrPermanentlyRejectedMessagesAreNeverRetried() {
    UUID ref = enqueue();
    admin()
        .update(
            "update delivery.email_outbox set created_at=clock_timestamp()-interval '2 hours',expires_at=clock_timestamp()-interval '1 hour' where reference_id=?",
            ref);
    var maintenanceWorker =
        worker(
            messages -> {
              throw new AssertionError("must not send expired message");
            });
    assertThat(maintenanceWorker.processOne()).isFalse();
    maintenanceWorker.maintain();
    assertThat(
            queue()
                .queryForObject(
                    "select state='EXPIRED' and payload is null from delivery.email_outbox where reference_id=?",
                    Boolean.class,
                    ref))
        .isTrue();
    ref = enqueue();
    assertThat(
            worker(
                    messages -> {
                      throw new MailAuthenticationException("permanent test rejection");
                    })
                .processOne())
        .isTrue();
    assertThat(
            queue()
                .queryForObject(
                    "select state='FAILED' and payload is null from delivery.email_outbox where reference_id=?",
                    Boolean.class,
                    ref))
        .isTrue();
  }

  @Test
  void leaseRecoveryFencesLateWorkerAndAllowsDuplicateDelivery() throws Exception {
    UUID ref = enqueue();
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    AtomicInteger accepted = new AtomicInteger();
    var slow =
        worker(
            messages -> {
              accepted.incrementAndGet();
              entered.countDown();
              try {
                if (!release.await(8, TimeUnit.SECONDS))
                  throw new AssertionError("barrier timeout");
              } catch (InterruptedException e) {
                throw new AssertionError(e);
              }
              throw new MailSendException("old worker failure after remote acceptance");
            });
    try (var executor = Executors.newSingleThreadExecutor()) {
      var first = executor.submit(slow::processOne);
      try {
        assertThat(entered.await(8, TimeUnit.SECONDS)).isTrue();
        admin()
            .update(
                "update delivery.email_outbox set lease_until=clock_timestamp()-interval '1 second' where reference_id=?",
                ref);
        assertThat(worker(messages -> accepted.incrementAndGet()).processOne()).isTrue();
      } finally {
        release.countDown();
      }
      assertThat(first.get(8, TimeUnit.SECONDS)).isTrue();
    }
    assertThat(accepted).hasValue(2);
    assertThat(
            queue()
                .queryForObject(
                    "select state='SENT' and attempts=2 and payload is null from delivery.email_outbox where reference_id=?",
                    Boolean.class,
                    ref))
        .isTrue();
  }

  @Test
  void cancellationAndRollbackDoNotLeaveDispatchableSecrets() {
    UUID ref = enqueue();
    new TransactionTemplate(manager).executeWithoutResult(s -> emails.cancel(ref));
    assertThat(
            worker(
                    messages -> {
                      throw new AssertionError("cancelled");
                    })
                .processOne())
        .isFalse();
    assertThatThrownBy(
            () ->
                new TransactionTemplate(manager)
                    .executeWithoutResult(
                        s -> {
                          emails.enqueue(
                              UUID.randomUUID(),
                              UUID.randomUUID(),
                              Instant.now().plusSeconds(3600),
                              "a@example.test",
                              "Test",
                              "secret");
                          throw new IllegalStateException("rollback");
                        }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(
            queue()
                .queryForObject(
                    "select count(*) from delivery.email_outbox where payload is not null",
                    Integer.class))
        .isZero();
    assertThatThrownBy(
            () -> queue().queryForObject("select count(*) from identity.users", Integer.class))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
    assertThatThrownBy(
            () ->
                jdbc.queryForObject(
                    "select payload from delivery.email_outbox where reference_id=?",
                    byte[].class,
                    ref))
        .isInstanceOf(org.springframework.dao.DataAccessException.class);
  }
}
