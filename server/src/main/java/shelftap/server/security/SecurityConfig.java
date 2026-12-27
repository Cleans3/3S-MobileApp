package shelftap.server.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import shelftap.server.auth.RefreshTokenRepository;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.member.MemberRepository;
import shelftap.server.member.StaffRepository;
import shelftap.server.requestlog.RequestLog;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
import shelftap.server.web.ErrorCode;
import shelftap.server.web.Problems;
import shelftap.server.web.RateLimitFilter;
import shelftap.server.web.RateLimiter;
import shelftap.server.web.RequestSizeFilter;
import shelftap.server.web.UserRateLimitFilter;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

/**
 * Stateless bearer-token API. CSRF is off because no cookie authenticates a request (the one cookie, the staff refresh token,
 * is accepted only on /api/auth routes that check an exact Origin and a custom header, see WebClientMode), CORS is off because the
 * web UI is served from the same origin, and every route not listed below is denied.
 */
@Configuration
class SecurityConfig {
    @Bean
    JwtDecoder jwtDecoder(JwtService jwt) {
        return jwt.decoder();
    }

    @Bean
    SecurityFilterChain api(HttpSecurity http, JsonMapper mapper, RateLimiter limiter, MemberRepository members,
                            StaffRepository staff, RefreshTokenRepository refreshTokens, ShelfTapProperties props, Clock clock,
                            ObjectProvider<RouteRules> extraRoutes) throws Exception {
        AuthenticationEntryPoint unauthenticated = (request, response, e) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            Problems.write(response, mapper, ErrorCode.TOKEN_INVALID, ErrorCode.TOKEN_INVALID.status,
                    "access token missing, expired or malformed", null);
        };
        AccessDeniedHandler denied = (request, response, e) ->
                Problems.write(response, mapper, ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN.status, "not allowed for this account", null);

        JwtAuthenticationConverter roles = new JwtAuthenticationConverter();
        roles.setJwtGrantedAuthoritiesConverter(jwt -> {
            RequestLog.caller(jwt); // every verified token passes here, before any filter can refuse the request
            return List.of(new SimpleGrantedAuthority("ROLE_" + jwt.getClaimAsString("role")));
        });

        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                        .frameOptions(f -> f.deny())
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .exceptionHandling(e -> e.authenticationEntryPoint(unauthenticated).accessDeniedHandler(denied))
                .oauth2ResourceServer(o -> o
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(denied)
                        .jwt(j -> j.jwtAuthenticationConverter(roles)))
                .authorizeHttpRequests(a -> { a
                        .requestMatchers(HttpMethod.POST, PublicRoutes.POST).permitAll() // also read by OpenApiConfig, so the API docs match
                        .requestMatchers(HttpMethod.GET, PublicRoutes.GET).permitAll()
                        .requestMatchers("/api/me/**", "/api/loans/**", "/api/reservations/**").hasRole("MEMBER")
                        .requestMatchers(HttpMethod.PUT, "/api/members/*/status").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/members/*/sessions").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/members/*/sessions").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/members/*").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/members/*/password").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/members", "/api/cards", "/api/cards/*/admin-response",
                                "/api/desk/loans", "/api/desk/returns", "/api/desk/exit-check", "/api/desk/holds-shelf", "/api/desk/open-shelf",
                                "/api/desk/copies/*/found", "/api/fines/*/pay", "/api/members/*/wallet/cash-topup", "/api/members/*/wallet/refund").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/members", "/api/members/*",
                                "/api/members/*/loans", "/api/members/*/fines", "/api/members/*/wallet", "/api/members/*/bills", "/api/members/*/payments",
                                "/api/desk/holds", "/api/desk/holds/to-clear", "/api/desk/lookup", "/api/desk/titles").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/cards/*/public-key", "/api/cards/*/status").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers("/api/desk/tickets", "/api/desk/tickets/**").hasAnyRole("LIBRARIAN", "ADMIN")
                        // Staff admin routes. GET /api/titles and /api/titles/* above stay public; the verbs below do not exist for the public.
                        .requestMatchers(HttpMethod.GET, "/api/staff/me").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/staff/reauth", "/api/staff/me/password").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers("/api/staff", "/api/staff/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/titles", "/api/titles/*/copies").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/titles/*", "/api/copies/*", "/api/copies/*/tag", "/api/members/*").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/titles/*").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/titles/*/copies", "/api/fines", "/api/reports/*", "/api/policy").hasAnyRole("LIBRARIAN", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/docs/**").hasRole("ADMIN") // generated OpenAPI, see OpenApiConfig
                        .requestMatchers(HttpMethod.GET, "/api/admin/request-log").hasRole("ADMIN")
                        ;
                    extraRoutes.orderedStream().forEach(r -> r.apply(a)); // profile-only routes (dev), before the deny-all
                    a.anyRequest().denyAll(); })
                .addFilterBefore(new RequestSizeFilter(props.maxRequestBody().toBytes(), mapper), BearerTokenAuthenticationFilter.class)
                .addFilterBefore(new RateLimitFilter(limiter, mapper, props.rateLimit()), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new SessionRevokedFilter(refreshTokens, mapper), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new UserRateLimitFilter(limiter, props.rateLimit().userMaxRequests(), mapper), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new PasswordChangeGateFilter(members, mapper), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new StaffPasswordGateFilter(staff, mapper), BearerTokenAuthenticationFilter.class)
                .addFilterAfter(new StaffStepUpFilter(clock, props.auth().staffStepUpAge(), mapper), BearerTokenAuthenticationFilter.class);
        return http.build();
    }
}
