package com.acme.saas.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AccountController {
  public record Registration(
      @NotBlank @Email @Size(max = 254) String email,
      @NotBlank @Size(max = 120) String displayName) {}

  public record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {}

  public record TokenRequest(
      @NotBlank @Size(max = 128) String token,
      @NotNull @Size(min = 12, max = 128) String password) {}

  private final AccountService accounts;
  private final PersistentRateLimiter limiter;

  public AccountController(AccountService accounts, PersistentRateLimiter limiter) {
    this.accounts = accounts;
    this.limiter = limiter;
  }

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void registerAccount(@Valid @RequestBody Registration body, HttpServletRequest request) {
    limiter.account("REGISTER", IdentityService.normalize(body.email()), request.getRemoteAddr());
    accounts.register(body.email(), body.displayName());
  }

  @PostMapping("/resend-verification")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void resendVerification(
      @Valid @RequestBody EmailRequest body, HttpServletRequest request) {
    issue(body, "VERIFICATION", request);
  }

  @PostMapping("/forgot-password")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void requestPasswordReset(
      @Valid @RequestBody EmailRequest body, HttpServletRequest request) {
    issue(body, "RESET", request);
  }

  private void issue(EmailRequest body, String purpose, HttpServletRequest request) {
    limiter.account(purpose, IdentityService.normalize(body.email()), request.getRemoteAddr());
    accounts.request(body.email(), purpose);
  }

  @PostMapping("/verify-email")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void verifyEmail(@Valid @RequestBody TokenRequest body, HttpServletRequest request) {
    limiter.consume("VERIFICATION", body.token(), request.getRemoteAddr());
    accounts.consume(body.token(), body.password(), "VERIFICATION");
  }

  @PostMapping("/reset-password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void resetPassword(@Valid @RequestBody TokenRequest body, HttpServletRequest request) {
    limiter.consume("RESET", body.token(), request.getRemoteAddr());
    accounts.consume(body.token(), body.password(), "RESET");
  }
}
