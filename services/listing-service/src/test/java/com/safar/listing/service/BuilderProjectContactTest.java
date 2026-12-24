package com.safar.listing.service;

import com.safar.listing.entity.BuilderProject;
import com.safar.listing.repository.BuilderProjectRepository;
import com.safar.listing.repository.ProjectUnitTypeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A builder's phone is only for the builder, never on the public project pages. */
class BuilderProjectContactTest {

    @Test
    void onlyTheBuilderSeesThePhone() {
        BuilderProjectRepository projects = mock(BuilderProjectRepository.class);
        BuilderProjectService service = new BuilderProjectService(
                projects, mock(ProjectUnitTypeRepository.class), null, null, null, null, null);
        UUID builder = UUID.randomUUID();
        BuilderProject p = BuilderProject.builder().id(UUID.randomUUID()).builderId(builder)
                .projectName("Test Towers").builderPhone("9000000000").viewsCount(0).build();
        when(projects.findById(p.getId())).thenReturn(Optional.of(p));
        when(projects.findByStatus(any(), any())).thenReturn(new PageImpl<>(List.of(p)));

        assertThat(service.getById(p.getId(), null).builderPhone()).isNull();
        assertThat(service.getById(p.getId(), UUID.randomUUID()).builderPhone()).isNull();
        assertThat(service.getById(p.getId(), builder).builderPhone()).isEqualTo("9000000000");
        assertThat(service.browseProjects(null, null, null, null, null, null, PageRequest.of(0, 5))
                .getContent().get(0).builderPhone()).isNull();
    }
}
