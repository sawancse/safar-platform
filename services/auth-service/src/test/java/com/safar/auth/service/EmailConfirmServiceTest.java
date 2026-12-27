package com.safar.auth.service;

import com.safar.auth.entity.User;
import com.safar.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EmailConfirmServiceTest {

    private final Map<String, String> store = new HashMap<>();
    private final UserRepository users = mock(UserRepository.class);
    private final JavaMailSender mail = mock(JavaMailSender.class);
    private final AuthService auth = mock(AuthService.class);
    private final RestTemplate rest = mock(RestTemplate.class);
    private final UUID id = UUID.randomUUID();
    private final User user = User.builder().id(id).email("skip@example.com").name("V").build();
    private OtpService otp;
    private EmailConfirmService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.increment(anyString())).thenAnswer(i ->
                Long.parseLong(store.merge(i.getArgument(0), "1", (a, b) -> "" + (Long.parseLong(a) + 1))));
        when(ops.get(any())).thenAnswer(i -> store.get(i.<String>getArgument(0)));
        doAnswer(i -> store.put(i.getArgument(0), i.getArgument(1))).when(ops).set(anyString(), anyString(), any(java.time.Duration.class));
        when(redis.delete(anyString())).thenAnswer(i -> store.remove(i.<String>getArgument(0)) != null);

        otp = new OtpService(redis, mail, mock(Msg91Client.class));
        org.springframework.test.util.ReflectionTestUtils.setField(otp, "otpExpiryMinutes", 10);
        service = new EmailConfirmService(users, otp, auth, rest);
        when(users.findById(id)).thenReturn(Optional.of(user));
        when(users.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());
    }

    private String codeFor(String email) {
        return store.get("otp:email-confirm:" + id + ":" + email);
    }

    @Test
    void rightCodeSavesTheNewEmail() {
        service.sendCode(id, " Good@Example.com ");
        var result = service.confirm(id, "good@example.com", codeFor("good@example.com"));

        assertThat(result.verified()).isTrue();
        assertThat(user.getEmail()).isEqualTo("good@example.com");
        assertThat(user.getEmailVerifiedAt()).isNotNull();
        verify(auth).syncExistingProfile(user);
        verify(rest).postForEntity(contains("/internal/emails/confirmed"), any(), eq(Void.class));
        // the old address never worked, so it gets no notice: only the code was sent
        verify(mail, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test
    void wrongCodeOrOtherAddressChangesNothing() {
        service.sendCode(id, "good@example.com");
        String code = codeFor("good@example.com");
        String wrong = code.equals("111111") ? "222222" : "111111";

        assertThatThrownBy(() -> service.confirm(id, "good@example.com", wrong)).isInstanceOf(EmailConfirmException.class);
        assertThatThrownBy(() -> service.confirm(id, "other@example.com", code)).isInstanceOf(EmailConfirmException.class);
        assertThat(user.getEmail()).isEqualTo("skip@example.com");
        verify(users, never()).save(any());
    }

    @Test
    void confirmCodeCannotBeUsedToLogIn() {
        service.sendCode(id, "good@example.com");
        assertThat(otp.isOtpValid("good@example.com", codeFor("good@example.com"))).isFalse();
    }

    @Test
    void codeWorksOnce() {
        service.sendCode(id, "good@example.com");
        String code = codeFor("good@example.com");
        service.confirm(id, "good@example.com", code);
        assertThatThrownBy(() -> service.confirm(id, "good@example.com", code)).isInstanceOf(EmailConfirmException.class);
    }

    @Test
    void anotherAccountsEmailIsRefused() {
        when(users.findByEmailIgnoreCase("taken@example.com"))
                .thenReturn(Optional.of(User.builder().id(UUID.randomUUID()).build()));
        assertThatThrownBy(() -> service.sendCode(id, "taken@example.com")).isInstanceOf(DuplicateAccountException.class);
        verifyNoInteractions(mail);
    }

    @Test
    void sixthCodeInAnHourIsRefusedEvenForNewAddresses() {
        for (int i = 0; i < 5; i++) service.sendCode(id, "a" + i + "@example.com");
        assertThatThrownBy(() -> service.sendCode(id, "a6@example.com")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void undeliverableAddressIsReported() {
        doThrow(new MailSendException("no")).when(mail).send(any(SimpleMailMessage.class));
        assertThatThrownBy(() -> service.sendCode(id, "bad@example.com")).isInstanceOf(EmailConfirmException.class);
        assertThat(codeFor("bad@example.com")).isNull();
    }

    @Test
    void replacingAVerifiedEmailWarnsTheOldAddress() {
        user.setEmailVerifiedAt(OffsetDateTime.now());
        service.sendCode(id, "good@example.com");
        service.confirm(id, "good@example.com", codeFor("good@example.com"));
        verify(mail).send(argThat((SimpleMailMessage m) -> "skip@example.com".equals(m.getTo()[0])));
    }

    @Test
    void statusStillAnswersWhenNotificationServiceIsDown() {
        when(rest.postForObject(anyString(), any(), eq(Map.class))).thenThrow(new ResourceAccessException("down"));
        var s = service.status(id);
        assertThat(s.email()).isEqualTo("skip@example.com");
        assertThat(s.verified()).isFalse();
        assertThat(s.notWorking()).isFalse();
    }
}
