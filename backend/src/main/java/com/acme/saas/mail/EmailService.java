package com.acme.saas.mail;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** Enqueues encrypted messages in the caller's business transaction. Never sends SMTP. */
@Service
public class EmailService {
  public record Message(String to, String subject, String text) {}

  private final JdbcTemplate jdbc;
  private final SecretKeySpec key;
  private final String keyId;
  private final SecureRandom random = new SecureRandom();
  private final JsonMapper json = JsonMapper.builder().build();

  public EmailService(
      JdbcTemplate jdbc,
      @Value("${app.mail.key}") String key,
      @Value("${app.mail.key-id}") String keyId) {
    this.jdbc = jdbc;
    byte[] bytes = HexFormat.of().parseHex(key);
    if (bytes.length != 32 || keyId.isBlank())
      throw new IllegalStateException("A named AES-256 email key is required");
    this.key = new SecretKeySpec(bytes, "AES");
    this.keyId = keyId;
  }

  public void enqueue(
      UUID reference,
      UUID generation,
      Instant expiry,
      String recipient,
      String subject,
      String text) {
    if (!TransactionSynchronizationManager.isActualTransactionActive())
      throw new IllegalStateException("Email enqueue requires a business transaction");
    byte[] nonce = new byte[12];
    random.nextBytes(nonce);
    try {
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
      byte[] payload =
          cipher.doFinal(
              json.writeValueAsString(new Message(recipient, subject, text))
                  .getBytes(StandardCharsets.UTF_8));
      jdbc.update(
          "insert into delivery.email_outbox(id,reference_id,generation,key_id,nonce,payload,expires_at) values (?,?,?,?,?,?,?)",
          UUID.randomUUID(),
          reference,
          generation,
          keyId,
          nonce,
          payload,
          java.sql.Timestamp.from(expiry));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException("Email encryption unavailable");
    }
  }

  public void cancel(UUID reference) {
    if (!TransactionSynchronizationManager.isActualTransactionActive())
      throw new IllegalStateException("Cancellation requires a business transaction");
    jdbc.update(
        "update delivery.email_outbox set state='CANCELLED',key_id=null,nonce=null,payload=null,lease_id=null,lease_until=null,updated_at=clock_timestamp() where reference_id=? and state in ('PENDING','PROCESSING')",
        reference);
  }
}
