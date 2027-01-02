package com.safar.services.config;

import com.safar.services.security.JwtAuthFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/**").permitAll()
                        // Let the error dispatch through so a server error shows as itself (500 + message)
                        // instead of a misleading 401 from re-running the security chain on /error.
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // Internal service-to-service (admin merge, etc.) — restricted to VPC in prod
                        .requestMatchers("/api/v1/internal/**").permitAll()
                        // Admin: dish catalog CRUD (must be before public GET dishes rule)
                        .requestMatchers("/api/v1/dishes/admin/**").authenticated()
                        // Public: dish catalog & cook matching
                        .requestMatchers(HttpMethod.GET, "/api/v1/dishes", "/api/v1/dishes/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/dishes/match-chefs").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/chefs/*/dish-offerings").permitAll()
                        .requestMatchers("/api/v1/chefs/admin/**").authenticated()
                        .requestMatchers("/api/v1/chefs/me").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/chefs/me/**").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/chefs/me/availability").authenticated()
                        // Chef-owned staff roster — auth required on ALL methods (overrides the public GET rule below)
                        .requestMatchers("/api/v1/chefs/me/staff", "/api/v1/chefs/me/staff/**").authenticated()
                        // Platform staff pool — admin only
                        .requestMatchers("/api/v1/staff/admin/**").authenticated()
                        .requestMatchers("/api/v1/chef-bookings/admin/**").authenticated()
                        .requestMatchers("/api/v1/chef-events/admin/**").authenticated()
                        .requestMatchers("/api/v1/chef-subscriptions/admin/**").authenticated()
                        .requestMatchers("/api/v1/chef-events/pricing/admin/**").authenticated()
                        .requestMatchers("/api/v1/chef-bookings/my", "/api/v1/chef-bookings/chef").authenticated()
                        .requestMatchers("/api/v1/chef-subscriptions/my", "/api/v1/chef-subscriptions/chef").authenticated()
                        .requestMatchers("/api/v1/chef-events/my", "/api/v1/chef-events/chef").authenticated()
                        .requestMatchers("/api/v1/chef-events/vendor/**").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/chef-events/*/claim").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/chef-events/*/location").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/chef-events/*/start-job-as-vendor").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/chef-events/*/complete-as-vendor").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/chef-events/pricing").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/chef-events/aggregate-ratings").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/chefs", "/api/v1/chefs/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/chefs/menus/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/chef-events").permitAll()
                        // Public: chef photos, calendar, cuisine pricing (read)
                        .requestMatchers(HttpMethod.GET, "/api/v1/chefs/photos/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/chefs/availability/*/calendar").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/chefs/cuisine-pricing/**").permitAll()
                        // Services-leg listings: admin queue + lifecycle (admin)
                        .requestMatchers("/api/v1/services/admin/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/fixed-prices").permitAll()
                        // Services-leg listings: vendor-owned ops
                        .requestMatchers("/api/v1/services/listings/me", "/api/v1/services/listings/me/**").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/listings").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/services/listings/*").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/listings/*/submit").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/listings/*/pause").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/listings/*/resume").authenticated()
                        .requestMatchers("/api/v1/services/listings/*/kyc-documents", "/api/v1/services/listings/*/kyc-documents/**").authenticated()
                        // Service items: vendor-owned writes, public reads
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/listings/*/items").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/listings/*/reviews").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/listings/*/coverage").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/items/*").permitAll()
                        .requestMatchers("/api/v1/services/listings/*/items/all").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/listings/*/items").authenticated()
                        .requestMatchers("/api/v1/services/items/**").authenticated()
                        // Vendor invites — token resolve is public (the token IS the auth)
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/invites/**").permitAll()
                        // Vendor's private job page: the token in the link is the key
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/jobs/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/jobs/*/location", "/api/v1/services/jobs/*/start",
                                "/api/v1/services/jobs/*/accept", "/api/v1/services/jobs/*/decline", "/api/v1/services/jobs/*/finish").permitAll()
                        .requestMatchers("/api/v1/services/jobs/*/rental", "/api/v1/services/jobs/*/rental/**").permitAll()
                        // Pandit vertical: matcher + muhurat (public, read-only, no PII)
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/pandit/match").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/pandit/muhurat").permitAll()
                        // Availability calendar: public read, vendor write (PUT rule first)
                        .requestMatchers(HttpMethod.PUT, "/api/v1/services/listings/*/availability").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/listings/*/availability").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/listings/*/venue-calendar").permitAll()
                        // Services-leg listings: public storefront browse
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/listings", "/api/v1/services/listings/by-slug/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/services/listings/*").permitAll()
                        // "Scan to book" QR: recording a scan is public (web /q redirect); stats need login
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/qr/scan").permitAll()
                        // WhatsApp opt-in / opt-out form (no login)
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/whatsapp/opt-in", "/api/v1/services/whatsapp/opt-out").permitAll()
                        // "Tell us what you need" form (no login)
                        .requestMatchers(HttpMethod.POST, "/api/v1/services/enquiries").permitAll()
                        // Meta WhatsApp webhook: checked by signature / verify token in the controller
                        .requestMatchers("/api/v1/services/whatsapp/webhook").permitAll()
                        .anyRequest().authenticated()
                )
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
                )
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }
}
