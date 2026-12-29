package com.safar.media;

import com.safar.media.config.GlobalExceptionHandler;
import com.safar.media.controller.MediaController;
import com.safar.media.service.LocalStorageGateway;
import com.safar.media.service.StorageRouter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.URI;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** ID documents, face videos and bank proofs open only for their owner or an admin, through a short link. */
class PrivateFilesTest {

    static final String FILES = "/api/v1/media/files/";
    static final String DOC = "vendor-kyc/owner-1/pan.jpg";

    @TempDir Path dir;
    LocalStorageGateway gw;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        gw = new LocalStorageGateway(dir.toString(), "https://api.test", "test-secret");
        gw.upload(DOC, new byte[]{1, 2, 3, 4}, "image/jpeg");
        gw.upload("service-items/owner-1/cake.jpg", new byte[]{5}, "image/jpeg");
        StorageRouter router = mock(StorageRouter.class);
        when(router.local()).thenReturn(gw);
        mvc = MockMvcBuilders.standaloneSetup(new MediaController(null, router))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private int askLink(String user, String role, String url) throws Exception {
        return mvc.perform(post("/api/v1/media/private-link").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + url + "\"}")
                        .principal(new UsernamePasswordAuthenticationToken(user, null, AuthorityUtils.createAuthorityList(role))))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void privateFolders_needALink_publicOnesDoNot() throws Exception {
        for (String f : new String[]{"kyc", "host-kyc", "vendor-kyc"}) {
            mvc.perform(get(URI.create(FILES + f + "/owner-1/pan.jpg"))).andExpect(status().isForbidden())
                    .andExpect(header().string("Cache-Control", "no-store"));
        }
        mvc.perform(get(URI.create(FILES + "service-items/owner-1/cake.jpg"))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "max-age=2592000, public"));
    }

    @Test
    void otherSpellingsOfAPrivateFolder_areRefused() {
        for (String k : new String[]{"VENDOR-KYC/owner-1/pan.jpg", "Vendor-Kyc/owner-1/pan.jpg", "./vendor-kyc/owner-1/pan.jpg",
                "service-items/../vendor-kyc/owner-1/pan.jpg", "ho\u017Ft-kyc/owner-1/pan.jpg", "\u212Ayc/owner-1/pan.jpg"}) {
            assertThat(gw.isPrivate(k)).as(k).isTrue();
        }
    }

    @Test
    void signedLink_opensTheFile_withoutBeingCached_andSupportsVideoSeeking() throws Exception {
        URI link = URI.create(gw.privateLink(DOC));
        mvc.perform(get(link)).andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1, 2, 3, 4}))
                .andExpect(header().string("Cache-Control", "no-store, private"));
        mvc.perform(get(link).header("Range", "bytes=0-1")).andExpect(status().isPartialContent());
    }

    @Test
    void changedExpiredOrUploadSignatures_areRefused() throws Exception {
        String query = URI.create(gw.privateLink(DOC)).getQuery();
        gw.upload("vendor-kyc/owner-2/pan.jpg", new byte[]{9}, "image/jpeg");
        mvc.perform(get(URI.create(FILES + "vendor-kyc/owner-2/pan.jpg?" + query))).andExpect(status().isForbidden());
        mvc.perform(get(URI.create(FILES + DOC + "?" + query.replaceFirst("exp=\\d", "exp=9")))).andExpect(status().isForbidden());

        String upload = URI.create(gw.generatePresignedUrl(DOC, "image/jpeg")).getQuery();
        mvc.perform(get(URI.create(FILES + DOC + "?" + upload))).andExpect(status().isForbidden());
        mvc.perform(put(URI.create("/api/v1/media/local-upload/" + DOC + "?" + query)).content(new byte[]{6}))
                .andExpect(status().isForbidden());
        assertThat(gw.verifyRead(DOC, 1L, "x")).isFalse();
    }

    @Test
    void onlyTheOwnerOrAnAdmin_getsALink() throws Exception {
        String url = "https://api.test" + FILES + DOC;
        assertThat(askLink("owner-1", "ROLE_HOST", url)).isEqualTo(200);
        assertThat(askLink("someone", "ROLE_ADMIN", url)).isEqualTo(200);
        assertThat(askLink("someone", "ROLE_HOST", url)).isEqualTo(403);
        assertThat(askLink("someone", "ROLE_HOST", "https://api.test" + FILES + "vendor-kyc/someone/../owner-1/pan.jpg")).isEqualTo(403);
        assertThat(askLink("vendor-kyc", "ROLE_HOST", url)).isEqualTo(403);
    }

    @Test
    void rentalPhotos_arePrivate_realImagesOnly_andOpenWithALink() throws Exception {
        StorageRouter router = mock(StorageRouter.class);
        when(router.local()).thenReturn(gw);
        MockMvc internal = MockMvcBuilders.standaloneSetup(new com.safar.media.controller.InternalPrivateFileController(router))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        String base = "/api/v1/internal/media/rental-photos/";
        byte[] jpg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        String body = internal.perform(post(base + java.util.UUID.randomUUID()).content(jpg)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String key = body.replaceAll(".*\"key\":\"([^\"]+)\".*", "$1");
        mvc.perform(get(URI.create(FILES + key))).andExpect(status().isForbidden());
        String links = internal.perform(post(base + "links").contentType(MediaType.APPLICATION_JSON).content("[\"" + key + "\"]"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String link = links.replaceAll(".*\"(https:[^\"]+)\".*", "$1");
        mvc.perform(get(URI.create(link.replace("https://api.test", "")))).andExpect(status().isOk()).andExpect(content().contentType("image/jpeg"));

        internal.perform(post(base + java.util.UUID.randomUUID()).content("<script>alert(1)</script>")).andExpect(status().isBadRequest());
        // never a way to open somebody's ID documents
        internal.perform(post(base + "links").contentType(MediaType.APPLICATION_JSON).content("[\"" + DOC + "\"]")).andExpect(status().isBadRequest());
    }
}
