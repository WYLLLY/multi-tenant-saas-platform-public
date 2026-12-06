package com.acme.saas.identity.security;

import com.acme.saas.identity.IdentityService;
import com.acme.saas.platform.web.ApiFailure;
import com.acme.saas.platform.web.ProblemResponses;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.savedrequest.NullRequestCache;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
  @Bean
  PasswordEncoder passwordEncoder() {
    return new DelegatingPasswordEncoder(
        "argon2id", Map.of("argon2id", new Argon2PasswordEncoder(16, 32, 1, 19456, 2)));
  }

  @Bean
  CookieSerializer cookieSerializer(
      Environment environment,
      @Value("${app.session.secure:true}") boolean secure,
      @Value("${app.session.cookie-name:__Host-SESSION}") String name) {
    if (environment.acceptsProfiles(Profiles.of("production"))
        && (!secure || !name.equals("__Host-SESSION")))
      throw new IllegalStateException("Production requires the secure __Host-SESSION cookie");
    var serializer = new DefaultCookieSerializer();
    serializer.setCookieName(name);
    serializer.setCookiePath("/");
    serializer.setUseHttpOnlyCookie(true);
    serializer.setUseSecureCookie(secure);
    serializer.setSameSite("Lax");
    return serializer;
  }

  @Bean
  SecurityFilterChain security(
      HttpSecurity http,
      ProblemResponses problems,
      Environment env,
      IdentityService identity,
      SessionAuthenticationProvider provider,
      @Value("${app.public-origin}") String origin)
      throws Exception {
    http.authenticationManager(
        new org.springframework.security.authentication.ProviderManager(
            java.util.List.of(provider)));
    http.authorizeHttpRequests(
        r -> {
          r.requestMatchers(
                  request -> {
                    int management = env.getProperty("local.management.port", Integer.class, -1);
                    int application = env.getProperty("local.server.port", Integer.class, -1);
                    return management > 0
                        && management != application
                        && request.getLocalPort() == management
                        && request.getRequestURI().startsWith("/actuator/")
                        && request.getMethod().equals("GET");
                  })
              .permitAll();
          r.requestMatchers("/actuator/health/liveness", "/actuator/health/readiness").permitAll();
          r.requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll();
          r.requestMatchers(
                  HttpMethod.POST,
                  "/api/v1/auth/login",
                  "/api/v1/auth/register",
                  "/api/v1/auth/verify-email",
                  "/api/v1/auth/resend-verification",
                  "/api/v1/auth/forgot-password",
                  "/api/v1/auth/reset-password")
              .permitAll();
          if (env.acceptsProfiles(Profiles.of("local"))
              && !env.acceptsProfiles(Profiles.of("production")))
            r.requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll();
          r.requestMatchers("/api/**").authenticated();
          r.anyRequest().denyAll();
        });
    http.formLogin(
        form ->
            form.loginPage("/login")
                .loginProcessingUrl("/api/v1/auth/login")
                .usernameParameter("email")
                .successHandler(
                    (request, response, authentication) -> {
                      response.setStatus(200);
                      response.setContentType("application/json");
                      response.getWriter().write("{\"authenticated\":true}");
                    })
                .failureHandler(
                    (request, response, exception) -> {
                      if (exception.getCause() instanceof ApiFailure failure)
                        problems.write(request, response, failure.status(), failure.code());
                      else if (exception
                          instanceof
                          org.springframework.security.authentication
                              .AuthenticationServiceException)
                        problems.write(
                            request,
                            response,
                            HttpStatus.SERVICE_UNAVAILABLE,
                            "AUTHENTICATION_UNAVAILABLE");
                      else
                        problems.write(
                            request, response, HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS");
                    }));
    http.exceptionHandling(
        e ->
            e.authenticationEntryPoint(
                    (request, response, exception) ->
                        problems.write(
                            request, response, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED"))
                .accessDeniedHandler(
                    (request, response, exception) ->
                        problems.write(
                            request,
                            response,
                            HttpStatus.FORBIDDEN,
                            exception instanceof CsrfException ? "CSRF_FAILED" : "ACCESS_DENIED")));
    http.addFilterBefore(
        new OriginFilter(origin, problems), org.springframework.security.web.csrf.CsrfFilter.class);
    http.addFilterAfter(
        new SessionRegistryFilter(identity, problems), SecurityContextHolderFilter.class);
    http.requestCache(cache -> cache.requestCache(new NullRequestCache()));
    http.headers(
        headers ->
            headers
                .contentSecurityPolicy(
                    csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                .referrerPolicy(
                    referrer ->
                        referrer.policy(
                            org.springframework.security.web.header.writers
                                .ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)));
    http.httpBasic(b -> b.disable()).logout(l -> l.disable());
    return http.build();
  }
}
