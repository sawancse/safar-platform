package com.safar.auth.service;

import com.safar.auth.dto.VerifyEmailOtpRequest;
import com.safar.auth.dto.VerifyOtpRequest;
import com.safar.auth.entity.User;
import com.safar.auth.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Signup submits the same OTP twice; it must survive until the account is created. */
@ExtendWith(MockitoExtension.class)
class AuthServiceOtpSignupTest {

    private static final String PHONE = "+919876543210";
    private static final String EMAIL = "new@example.com";
    private static final String OTP = "482913";

    @Mock UserRepository userRepository;
    @Mock OtpService otpService;
    @Mock JwtService jwtService;
    @Mock RestTemplate restTemplate;
    @Mock GoogleTokenVerifier googleTokenVerifier;
    @Mock AppleTokenVerifier appleTokenVerifier;
    @Mock StringRedisTemplate redis;

    @InjectMocks AuthService authService;

    @Test
    void phoneSignup_otpSurvivesNameRequired_thenConsumedOnSuccess() {
        when(otpService.isOtpValid(PHONE, OTP)).thenReturn(true);
        when(userRepository.findByPhone(PHONE)).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));

        assertThatThrownBy(() -> authService.verifyOtpAndLogin(
                new VerifyOtpRequest(PHONE, OTP, null, null)))
                .hasMessageContaining("Name is required");
        verify(otpService, never()).consumeOtp(anyString());

        authService.verifyOtpAndLogin(new VerifyOtpRequest(PHONE, OTP, "Ravi Kumar", EMAIL));
        verify(otpService).consumeOtp(PHONE);
    }

    @Test
    void emailSignup_otpSurvivesNameRequired_thenConsumedOnSuccess() {
        when(otpService.isOtpValid(EMAIL, OTP)).thenReturn(true);
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.empty());
        when(userRepository.findByPhone(PHONE)).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));

        assertThatThrownBy(() -> authService.verifyEmailOtpAndLogin(
                new VerifyEmailOtpRequest(EMAIL, OTP, null, null)))
                .hasMessageContaining("Name is required");
        verify(otpService, never()).consumeOtp(anyString());

        authService.verifyEmailOtpAndLogin(new VerifyEmailOtpRequest(EMAIL, OTP, "Ravi Kumar", PHONE));
        verify(otpService).consumeOtp(EMAIL);
    }

    @Test
    void phoneSignup_profileServiceDown_keepsOtpForRetry() {
        when(otpService.isOtpValid(PHONE, OTP)).thenReturn(true);
        when(userRepository.findByPhone(PHONE)).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
        when(restTemplate.postForEntity(anyString(), any(), eq(Void.class)))
                .thenThrow(new ResourceAccessException("down"));

        assertThatThrownBy(() -> authService.verifyOtpAndLogin(
                new VerifyOtpRequest(PHONE, OTP, "Ravi Kumar", EMAIL)))
                .hasMessageContaining("Profile service is unavailable");
        verify(otpService, never()).consumeOtp(anyString());
    }

    @Test
    void wrongOtp_rejected() {
        when(otpService.isOtpValid(PHONE, OTP)).thenReturn(false);

        assertThatThrownBy(() -> authService.verifyOtpAndLogin(
                new VerifyOtpRequest(PHONE, OTP, "Ravi Kumar", EMAIL)))
                .hasMessageContaining("Invalid or expired OTP");
        verify(otpService, never()).consumeOtp(anyString());
    }

    @Test
    void phoneSignup_emailOfExistingAccount_isNotLinked() {
        User victim = User.builder().email(EMAIL).build(); // email-only account, no phone
        when(otpService.isOtpValid(PHONE, OTP)).thenReturn(true);
        when(userRepository.findByPhone(PHONE)).thenReturn(Optional.empty());
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.of(victim));

        assertThatThrownBy(() -> authService.verifyOtpAndLogin(
                new VerifyOtpRequest(PHONE, OTP, "Mallory", EMAIL)))
                .isInstanceOf(DuplicateAccountException.class);
        assertThat(victim.getPhone()).isNull();
        verify(userRepository, never()).save(any());
        verifyNoInteractions(jwtService);
    }

    @Test
    void emailSignup_phoneOfExistingAccount_isNotLinked() {
        User victim = User.builder().phone(PHONE).build(); // phone-only account, no email
        when(otpService.isOtpValid(EMAIL, OTP)).thenReturn(true);
        when(userRepository.findByEmailIgnoreCase(EMAIL)).thenReturn(Optional.empty());
        when(userRepository.findByPhone(PHONE)).thenReturn(Optional.of(victim));

        assertThatThrownBy(() -> authService.verifyEmailOtpAndLogin(
                new VerifyEmailOtpRequest(EMAIL, OTP, "Mallory", PHONE)))
                .isInstanceOf(DuplicateAccountException.class);
        assertThat(victim.getEmail()).isNull();
        verify(userRepository, never()).save(any());
        verifyNoInteractions(jwtService);
    }
}
