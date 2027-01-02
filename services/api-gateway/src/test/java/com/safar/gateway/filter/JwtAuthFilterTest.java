package com.safar.gateway.filter;

import com.safar.gateway.security.JwtUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JwtAuthFilterTest {

    @Mock JwtUtil jwtUtil;
    @InjectMocks JwtAuthFilter filter;

    private static final UUID USER_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final String VALID_TOKEN = "valid.jwt.token";

    @BeforeEach
    void setUp() {
        Claims claims = mock(Claims.class);
        when(claims.getSubject()).thenReturn(USER_ID.toString());
        when(jwtUtil.validateToken(VALID_TOKEN)).thenReturn(claims);
        when(jwtUtil.extractRole(claims)).thenReturn("GUEST");
    }

    @Test
    void publicAuthPath_noToken_passesThrough() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auth/otp/send").build());

        AtomicBoolean chainCalled = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> { chainCalled.set(true); return Mono.empty(); };

        filter.filter(exchange, chain).block();

        assertThat(chainCalled.get()).isTrue();
        verifyNoInteractions(jwtUtil);
    }

    @Test
    void assistantChat_isPublic_butOtherAiToolsAreNot() {
        MockServerWebExchange chat = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/ai/assistant/chat").build());
        MockServerWebExchange scout = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/ai/scout/generate-leads").build());
        AtomicReference<String> reached = new AtomicReference<>("");
        GatewayFilterChain chain = ex -> {
            reached.updateAndGet(r -> r + ex.getRequest().getPath().value());
            return Mono.empty();
        };

        filter.filter(chat, chain).block();
        filter.filter(scout, chain).block();

        assertThat(reached.get()).isEqualTo("/api/v1/ai/assistant/chat");
        assertThat(scout.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void serviceBookings_needLogin_exceptCreatingARequest() {
        for (String path : java.util.List.of("/api/v1/chef-events", "/api/v1/chef-events/" + USER_ID,
                "/api/v1/chef-events/" + USER_ID + "/invoice", "/api/v1/chef-events/vendor/my",
                "/api/v1/chef-bookings/" + USER_ID, "/api/v1/chef-bookings/" + USER_ID + "/tracking",
                "/api/v1/chef-bookings/" + USER_ID + "/invoice")) {
            MockServerWebExchange read = MockServerWebExchange.from(MockServerHttpRequest.get(path).build());
            filter.filter(read, ex -> Mono.empty()).block();
            assertThat(read.getResponse().getStatusCode()).as(path).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        AtomicBoolean created = new AtomicBoolean(false);
        AtomicBoolean ratings = new AtomicBoolean(false);
        filter.filter(MockServerWebExchange.from(MockServerHttpRequest.post("/api/v1/chef-events").build()),
                ex -> { created.set(true); return Mono.empty(); }).block();
        filter.filter(MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/chef-events/aggregate-ratings").build()),
                ex -> { ratings.set(true); return Mono.empty(); }).block();
        assertThat(created.get()).isTrue();
        assertThat(ratings.get()).isTrue();
    }

    @Test
    void publicGetListing_noToken_passesThrough() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/listings?city=Mumbai").build());

        AtomicBoolean chainCalled = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> { chainCalled.set(true); return Mono.empty(); };

        filter.filter(exchange, chain).block();

        assertThat(chainCalled.get()).isTrue();
        verifyNoInteractions(jwtUtil);
    }

    @Test
    void protectedPath_noToken_returns401() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me/taste-profile").build());

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void protectedPath_validToken_forwardsWithUserHeaders() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me/taste-profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + VALID_TOKEN)
                        .build());

        AtomicReference<ServerWebExchange> captured = new AtomicReference<>();
        GatewayFilterChain chain = ex -> { captured.set(ex); return Mono.empty(); };

        filter.filter(exchange, chain).block();

        assertThat(captured.get()).isNotNull();
        assertThat(captured.get().getRequest().getHeaders().getFirst("X-User-Id"))
                .isEqualTo(USER_ID.toString());
        assertThat(captured.get().getRequest().getHeaders().getFirst("X-User-Role"))
                .isEqualTo("GUEST");
    }

    @Test
    void protectedPath_invalidToken_returns401() {
        when(jwtUtil.validateToken("bad.token")).thenThrow(new JwtException("invalid"));

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me/taste-profile")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer bad.token")
                        .build());

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void protectedPath_malformedHeader_returns401() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me/taste-profile")
                        .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")
                        .build());

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void postListing_noToken_returns401() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/listings").build());

        filter.filter(exchange, ex -> Mono.empty()).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private ServerWebExchange forwarded(MockServerHttpRequest request) {
        AtomicReference<ServerWebExchange> captured = new AtomicReference<>();
        filter.filter(MockServerWebExchange.from(request),
                ex -> { captured.set(ex); return Mono.empty(); }).block();
        return captured.get();
    }

    private HttpStatus rejected(MockServerHttpRequest request) {
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        filter.filter(exchange, ex -> { chainCalled.set(true); return Mono.empty(); }).block();
        assertThat(chainCalled.get()).as("must not be forwarded").isFalse();
        return (HttpStatus) exchange.getResponse().getStatusCode();
    }

    @Test
    void publicPath_noToken_stripsSpoofedIdentity() {
        HttpHeaders h = forwarded(MockServerHttpRequest.get("/api/v1/listings")
                .header("X-User-Id", "attacker").header("x-user-role", "ADMIN").build())
                .getRequest().getHeaders();
        assertThat(h.containsKey("X-User-Id")).isFalse();
        assertThat(h.containsKey("X-User-Role")).isFalse();
    }

    @Test
    void publicPath_invalidToken_stripsSpoofedIdentity() {
        when(jwtUtil.validateToken("bad.token")).thenThrow(new JwtException("invalid"));
        HttpHeaders h = forwarded(MockServerHttpRequest.get("/api/v1/listings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer bad.token")
                .header("X-User-Id", "attacker").header("X-User-Role", "ADMIN").build())
                .getRequest().getHeaders();
        assertThat(h.containsKey("X-User-Id")).isFalse();
        assertThat(h.containsKey("X-User-Role")).isFalse();
    }

    @Test
    void validToken_overridesSpoofedIdentity() {
        HttpHeaders h = forwarded(MockServerHttpRequest.get("/api/v1/users/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + VALID_TOKEN)
                .header("X-User-Id", "attacker", "attacker2").header("X-User-Role", "ADMIN").build())
                .getRequest().getHeaders();
        assertThat(h.get("X-User-Id")).containsExactly(USER_ID.toString());
        assertThat(h.get("X-User-Role")).containsExactly("GUEST");
    }

    @Test
    void sensitiveAuthPaths_noToken_return401() {
        for (String p : new String[]{"admin/impersonate", "device/trust", "devices", "devices/all",
                "password/set", "password/change", "pin/set", "pin/change", "pin/reset", "pin",
                "some-future-endpoint", "admin/%69mpersonate"}) {
            assertThat(rejected(MockServerHttpRequest.method(org.springframework.http.HttpMethod.POST,
                    java.net.URI.create("/api/v1/auth/" + p))
                    .header("X-User-Id", "attacker").header("X-User-Role", "ADMIN").build()))
                    .as(p).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
    }

    @Test
    void loginPaths_noToken_passThrough() {
        for (String p : new String[]{"otp/send", "otp/verify", "otp/email/send", "otp/email/verify",
                "otp/whatsapp/send", "google/signin", "apple/signin", "refresh", "logout", "logout-all",
                "device/check", "password/signin", "password/reset", "check-method",
                "identifier/exists", "auth-options", "pin/signin", "pin/forgot", "pin/check"}) {
            assertThat(forwarded(MockServerHttpRequest.post("/api/v1/auth/" + p).build())).as(p).isNotNull();
        }
    }

    @Test
    void customerEnquiry_onlySendingIsPublic() {
        assertThat(forwarded(MockServerHttpRequest.post("/api/v1/services/enquiries").build())).isNotNull();
        assertThat(forwarded(MockServerHttpRequest.get("/api/v1/services/enquiries").build())).isNull();
        assertThat(forwarded(MockServerHttpRequest.get("/api/v1/services/admin/enquiries").build())).isNull();
        assertThat(forwarded(MockServerHttpRequest.post("/api/v1/services/admin/enquiries/1").build())).isNull();
    }

    @Test
    void internalPaths_blockedEvenWithToken() {
        for (String p : new String[]{"/api/v1/internal/bookings/x", "/api/v1/%69nternal/bookings/x",
                "/api/v1/internal;a=b/bookings/x", "/api/v1/messages/internal",
                "/api/v1/insurance/marketplace/internal/issue"}) {
            assertThat(rejected(MockServerHttpRequest.method(org.springframework.http.HttpMethod.POST,
                    java.net.URI.create(p))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + VALID_TOKEN).build()))
                    .as(p).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void vendorJobPage_isPublic_onlyForItsOwnActions() {
        String job = "/api/v1/services/jobs/abcDEF123_-abcDEF123_-abcDEF123_-";
        java.util.List<String> reached = new java.util.ArrayList<>();
        for (var req : java.util.List.of(MockServerHttpRequest.get(job), MockServerHttpRequest.post(job + "/location"),
                MockServerHttpRequest.post(job + "/start"), MockServerHttpRequest.post(job + "/accept"),
                MockServerHttpRequest.post(job + "/decline"), MockServerHttpRequest.post(job + "/finish"),
                MockServerHttpRequest.get(job + "/finish"), MockServerHttpRequest.get(job + "/accept"), MockServerHttpRequest.post(job),
                MockServerHttpRequest.get(job + "/location"), MockServerHttpRequest.post(job + "/other"),
                MockServerHttpRequest.post("/api/v1/chef-events/" + USER_ID + "/vendor/" + USER_ID + "/job-link"))) {
            MockServerWebExchange ex = MockServerWebExchange.from(req.build());
            filter.filter(ex, e -> { reached.add(e.getRequest().getMethod() + " " + e.getRequest().getPath().value()); return Mono.empty(); }).block();
        }
        assertThat(reached).containsExactly("GET " + job, "POST " + job + "/location", "POST " + job + "/start",
                "POST " + job + "/accept", "POST " + job + "/decline", "POST " + job + "/finish");
        assertThat(RequestLoggingFilter.hideSecret(job + "/start")).isEqualTo("/api/v1/services/jobs/***/start");
        assertThat(RequestLoggingFilter.hideSecret("/api/v1/services/listings/x")).isEqualTo("/api/v1/services/listings/x");
    }

    @Test
    void rentalPhotosOnTheJobPage_arePublic_butNotOnABooking() {
        String job = "/api/v1/services/jobs/abcDEF123_-abcDEF123_-/rental", event = "/api/v1/chef-events/" + USER_ID + "/rental";
        java.util.List<String> reached = new java.util.ArrayList<>();
        for (var req : java.util.List.of(MockServerHttpRequest.get(job), MockServerHttpRequest.post(job + "/photos"),
                MockServerHttpRequest.post(job + "/photos/" + USER_ID + "/remove"), MockServerHttpRequest.post(job + "/delivery"),
                MockServerHttpRequest.post(job + "/return"), MockServerHttpRequest.post(job + "/answer"), MockServerHttpRequest.delete(job + "/photos"),
                MockServerHttpRequest.get(event), MockServerHttpRequest.post(event + "/photos"), MockServerHttpRequest.post(event + "/answer"),
                MockServerHttpRequest.get("/api/v1/chef-events/admin/damage-claims"))) {
            filter.filter(MockServerWebExchange.from(req.build()), e -> { reached.add(e.getRequest().getPath().value()); return Mono.empty(); }).block();
        }
        assertThat(reached).containsExactly(job, job + "/photos", job + "/photos/" + USER_ID + "/remove", job + "/delivery", job + "/return");
    }
}
