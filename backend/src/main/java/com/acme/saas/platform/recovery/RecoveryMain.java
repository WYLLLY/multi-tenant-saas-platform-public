package com.acme.saas.platform.recovery;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.DriverManager;
import java.time.Instant;

/** One-shot administrator CLI; its environment is never supplied to the web service. */
public final class RecoveryMain {
  private RecoveryMain() {}

  public static void main(String[] args) {
    try {
      if (args.length != 1 && args.length != 4) throw new IllegalArgumentException();
      String action = args[0];
      if (!java.util.Set.of("snapshot", "check-quarantine", "reconcile", "release")
          .contains(action)) throw new IllegalArgumentException();
      if (java.util.Set.of("snapshot", "check-quarantine").contains(action) != (args.length == 1))
        throw new IllegalArgumentException();
      try (var c =
          DriverManager.getConnection(
              required("OPERATOR_DATABASE_URL"),
              required("OPERATOR_DB_USER"),
              required("OPERATOR_DB_PASSWORD"))) {
        if (action.equals("snapshot")) System.out.println(RecoveryOperations.snapshot(c));
        else if (action.equals("check-quarantine")) {
          RecoveryOperations.checkQuarantine(c);
          System.out.println("{\"verified\":true}");
        } else {
          String text;
          if (args[1].equals("-")) {
            byte[] input = System.in.readNBytes(5_000_001);
            if (input.length > 5_000_000) throw new IllegalArgumentException();
            text = new String(input, StandardCharsets.UTF_8);
          } else {
            Path proof = Path.of(args[1]);
            if (Files.size(proof) > 5_000_000) throw new IllegalArgumentException();
            text = Files.readString(proof, StandardCharsets.UTF_8);
          }
          if (action.equals("reconcile"))
            RecoveryOperations.reconcile(c, text, args[2], Instant.parse(args[3]));
          else RecoveryOperations.release(c, text, args[2], Instant.parse(args[3]));
          System.out.println("{\"operation\":\"" + action + "\",\"verified\":true}");
        }
      }
    } catch (Exception failure) {
      System.err.println(
          "Recovery operation refused; no reopening was authorized. Review the offline runbook.");
      System.exit(1);
    }
  }

  private static String required(String key) {
    String value = System.getenv(key);
    if (value == null || value.isBlank()) throw new IllegalArgumentException();
    return value;
  }
}
