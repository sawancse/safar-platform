package com.safar.media.service;

import com.safar.media.dto.ConfirmUploadRequest;
import com.safar.media.dto.PresignResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MediaServiceTest {

    @Mock StorageRouter storage;
    @Mock StorageGateway gateway;
    @Mock ImageResizeService imageResizeService;
    @Mock KafkaTemplate<String, String> kafka;

    @InjectMocks MediaService mediaService;

    private final UUID listingId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        lenient().when(storage.current()).thenReturn(gateway);
        lenient().when(gateway.name()).thenReturn("s3");
        lenient().when(gateway.publicUrl(anyString()))
                .thenAnswer(inv -> "https://cdn.test.safar.in/" + inv.getArgument(0));
    }

    @Test
    void generatePresignedUrl_photo_returnsValidResponse() {
        when(gateway.generatePresignedUrl(anyString(), eq("image/jpeg")))
                .thenReturn("https://s3.amazonaws.com/presigned-url");

        PresignResponse resp = mediaService.generatePresignedUrl("PHOTO", "image/jpeg", listingId);

        assertThat(resp.uploadUrl()).isEqualTo("https://s3.amazonaws.com/presigned-url");
        assertThat(resp.s3Key()).contains("listings/" + listingId + "/photo/");
        assertThat(resp.cdnUrl()).startsWith("https://cdn.test.safar.in/");
        assertThat(resp.mediaId()).isNotNull();
    }

    @Test
    void confirmUpload_video_sufficientDuration_publishesKafkaEvent() {
        ConfirmUploadRequest req = new ConfirmUploadRequest(
                UUID.randomUUID(), listingId, "listings/" + listingId + "/video/test",
                "VIDEO", 90);

        mediaService.confirmUpload(req);

        verify(kafka).send(eq("media.uploaded"), eq(listingId.toString()), anyString());
    }

    @Test
    void confirmUpload_video_tooShort_throws() {
        ConfirmUploadRequest req = new ConfirmUploadRequest(
                UUID.randomUUID(), listingId, "listings/" + listingId + "/video/test",
                "VIDEO", 30);

        assertThatThrownBy(() -> mediaService.confirmUpload(req))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("60 seconds");
    }

    @Test
    void confirmUpload_video_exactly60Seconds_succeeds() {
        ConfirmUploadRequest req = new ConfirmUploadRequest(
                UUID.randomUUID(), listingId, "listings/" + listingId + "/video/test",
                "VIDEO", 60);

        mediaService.confirmUpload(req);

        verify(kafka).send(eq("media.uploaded"), eq(listingId.toString()), anyString());
    }

    @Test
    void confirmUpload_photo_withResizeEnabled_generatesThumb() {
        when(imageResizeService.isEnabled()).thenReturn(true);
        when(imageResizeService.resize(anyString(), any(StorageGateway.class)))
                .thenReturn("https://cdn.test.safar.in/listings/photo/test_thumb.jpg");

        ConfirmUploadRequest req = new ConfirmUploadRequest(
                UUID.randomUUID(), listingId, "listings/" + listingId + "/photo/test",
                "PHOTO", 0);

        mediaService.confirmUpload(req);

        verify(imageResizeService).resize(eq(req.s3Key()), eq(gateway));
        verify(kafka).send(eq("media.uploaded"), eq(listingId.toString()),
                argThat(event -> event.contains("thumbUrl") && event.contains("_thumb")));
    }

    @Test
    void confirmUpload_photo_withResizeDisabled_skipsResize() {
        when(imageResizeService.isEnabled()).thenReturn(false);

        ConfirmUploadRequest req = new ConfirmUploadRequest(
                UUID.randomUUID(), listingId, "listings/" + listingId + "/photo/test",
                "PHOTO", 0);

        mediaService.confirmUpload(req);

        verify(imageResizeService, never()).resize(anyString(), any(StorageGateway.class));
        verify(kafka).send(eq("media.uploaded"), eq(listingId.toString()), anyString());
    }

    @Test
    void confirmUpload_kafkaEventContainsApprovedStatus() {
        ConfirmUploadRequest req = new ConfirmUploadRequest(
                UUID.randomUUID(), listingId, "listings/" + listingId + "/video/test",
                "VIDEO", 120);

        mediaService.confirmUpload(req);

        verify(kafka).send(eq("media.uploaded"), eq(listingId.toString()),
                argThat(event -> event.contains("APPROVED")));
    }
}
