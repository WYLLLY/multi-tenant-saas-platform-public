package com.acme.saas.mail;

import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mail.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Claims and finalizes in short SQL transactions; the SMTP call has no open transaction. */
public final class OutboxWorker {
  private record Job(
      UUID id, UUID lease, String keyId, byte[] nonce, byte[] payload, int attempts) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final MailSender sender;
  private final SecretKeySpec key;
  private final String keyId, from;
  private final JsonMapper json = JsonMapper.builder().build();

  public OutboxWorker(DataSource source, MailSender sender, String key, String keyId, String from) {
    this.jdbc = new JdbcTemplate(source);
    this.tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    this.sender = sender;
    this.key = new SecretKeySpec(HexFormat.of().parseHex(key), "AES");
    this.keyId = keyId;
    this.from = from;
    tx.setTimeout(10);
  }

  /** Each scheduled pass releases expired material without waiting behind an in-flight row. */
  public void maintain() {
    tx.executeWithoutResult(
        status -> {
          jdbc.update(
              """
              with expired as (
                select id from delivery.email_outbox
                where state in ('PENDING','PROCESSING')
                  and (expires_at<=statement_timestamp() or
                    (attempts>=6 and (state='PENDING' or lease_until<=statement_timestamp())))
                order by expires_at,id for update skip locked limit 100
              )
              update delivery.email_outbox e set
                state=case when e.expires_at<=statement_timestamp() then 'EXPIRED' else 'FAILED' end,
                payload=null,nonce=null,key_id=null,lease_id=null,lease_until=null,
                updated_at=statement_timestamp()
              from expired where e.id=expired.id
              """);
          jdbc.update(
              """
              with old as (
                select id from delivery.email_outbox
                where state in ('SENT','FAILED','CANCELLED','EXPIRED')
                  and updated_at<statement_timestamp()-interval '7 days'
                order by updated_at,id for update skip locked limit 100
              )
              delete from delivery.email_outbox e using old where e.id=old.id
              """);
        });
  }

  public boolean processOne() {
    Job job =
        tx.execute(
            status -> {
              UUID lease = UUID.randomUUID();
              var jobs =
                  jdbc.query(
                      """
        with candidate as (
          select id from delivery.email_outbox where expires_at>clock_timestamp() and attempts<6
          and ((state='PENDING' and next_attempt_at<=clock_timestamp()) or (state='PROCESSING' and lease_until<=clock_timestamp()))
          order by next_attempt_at,id for update skip locked limit 1
        ) update delivery.email_outbox e set state='PROCESSING',attempts=e.attempts+1,lease_id=?,lease_until=clock_timestamp()+interval '2 minutes',updated_at=clock_timestamp()
        from candidate c where e.id=c.id returning e.id,e.key_id,e.nonce,e.payload,e.attempts
        """,
                      (r, n) ->
                          new Job(
                              r.getObject(1, UUID.class),
                              lease,
                              r.getString(2),
                              r.getBytes(3),
                              r.getBytes(4),
                              r.getInt(5)),
                      lease);
              return jobs.isEmpty() ? null : jobs.getFirst();
            });
    if (job == null) return false;
    String outcome = "SENT";
    try {
      if (!keyId.equals(job.keyId())) throw new IllegalStateException("Email key unavailable");
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, job.nonce()));
      var payload = json.readValue(cipher.doFinal(job.payload()), EmailService.Message.class);
      // Recheck lease/state/expiry just before dispatch. Cancellation cannot recall a send already
      // in flight.
      if (!Boolean.TRUE.equals(
          jdbc.queryForObject(
              "select state='PROCESSING' and lease_id=? and lease_until>clock_timestamp() and expires_at>clock_timestamp() from delivery.email_outbox where id=?",
              Boolean.class,
              job.lease(),
              job.id()))) return true;
      var message = new SimpleMailMessage();
      message.setFrom(from);
      message.setTo(payload.to());
      message.setSubject(payload.subject());
      message.setText(payload.text());
      sender.send(message);
    } catch (MailException failure) {
      outcome = permanent(failure) || job.attempts() >= 6 ? "FAILED" : "PENDING";
    } catch (java.security.GeneralSecurityException | IllegalStateException failure) {
      outcome = "FAILED";
    }
    String result = outcome;
    int delay =
        switch (job.attempts()) {
          case 1 -> 60;
          case 2 -> 300;
          case 3 -> 900;
          case 4 -> 3600;
          default -> 21600;
        };
    tx.executeWithoutResult(
        status ->
            jdbc.update(
                """
      update delivery.email_outbox set
        state=case when expires_at<=statement_timestamp() then 'EXPIRED' else ? end,
        next_attempt_at=statement_timestamp()+(? * interval '1 second'),
        payload=case when ?='PENDING' and expires_at>statement_timestamp() then payload else null end,
        nonce=case when ?='PENDING' and expires_at>statement_timestamp() then nonce else null end,
        key_id=case when ?='PENDING' and expires_at>statement_timestamp() then key_id else null end,
        lease_id=null,lease_until=null,updated_at=statement_timestamp()
      where id=? and lease_id=? and state='PROCESSING'
      """,
                result,
                delay,
                result,
                result,
                result,
                job.id(),
                job.lease()));
    return true;
  }

  private static boolean permanent(Throwable failure) {
    if (failure instanceof MailAuthenticationException) return true;
    if (failure instanceof org.eclipse.angus.mail.smtp.SMTPAddressFailedException smtp
        && smtp.getReturnCode() >= 500) return true;
    if (failure instanceof org.eclipse.angus.mail.smtp.SMTPSendFailedException smtp
        && smtp.getReturnCode() >= 500) return true;
    if (failure instanceof MailSendException send)
      for (Exception nested : send.getMessageExceptions()) if (permanent(nested)) return true;
    return failure.getCause() != null
        && failure.getCause() != failure
        && permanent(failure.getCause());
  }
}
