package com.cloudforge.platform.application;

import com.cloudforge.platform.common.DuplicateResourceException;
import com.cloudforge.platform.common.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApplicationServiceTest {

    @Mock
    private ApplicationRepository repository;

    private ApplicationService service;

    @BeforeEach
    void setUp() {
        service = new ApplicationService(repository);
    }

    @Test
    void create_savesTrimmedApplicationAndDefaultsBranchToMainWhenBlank() {
        CreateApplicationRequest request = new CreateApplicationRequest(
            "  demo-app  ",
            "  https://github.com/sametevlice/cloudforge  ",
            "   "
        );

        when(repository.existsByNameIgnoreCase("demo-app")).thenReturn(false);
        when(repository.existsByRepositoryUrl("https://github.com/sametevlice/cloudforge"))
            .thenReturn(false);
        when(repository.save(any(CloudApplication.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        ApplicationResponse response = service.create(request);

        ArgumentCaptor<CloudApplication> captor = ArgumentCaptor.forClass(CloudApplication.class);
        verify(repository).save(captor.capture());

        CloudApplication saved = captor.getValue();
        assertThat(saved.getName()).isEqualTo("demo-app");
        assertThat(saved.getRepositoryUrl()).isEqualTo("https://github.com/sametevlice/cloudforge");
        assertThat(saved.getDefaultBranch()).isEqualTo("main");
        assertThat(response.name()).isEqualTo("demo-app");
        assertThat(response.defaultBranch()).isEqualTo("main");
    }

    @Test
    void create_throwsDuplicateResourceWhenApplicationNameAlreadyExists() {
        CreateApplicationRequest request = new CreateApplicationRequest(
            "demo-app",
            "https://github.com/sametevlice/cloudforge",
            "main"
        );

        when(repository.existsByNameIgnoreCase("demo-app")).thenReturn(true);

        assertThatThrownBy(() -> service.create(request))
            .isInstanceOf(DuplicateResourceException.class)
            .hasMessageContaining("demo-app");

        verify(repository, never()).save(any());
    }

    @Test
    void create_throwsDuplicateResourceWhenRepositoryUrlAlreadyExists() {
        CreateApplicationRequest request = new CreateApplicationRequest(
            "demo-app",
            "https://github.com/sametevlice/cloudforge",
            "main"
        );

        when(repository.existsByNameIgnoreCase("demo-app")).thenReturn(false);
        when(repository.existsByRepositoryUrl("https://github.com/sametevlice/cloudforge"))
            .thenReturn(true);

        assertThatThrownBy(() -> service.create(request))
            .isInstanceOf(DuplicateResourceException.class)
            .hasMessageContaining("https://github.com/sametevlice/cloudforge");

        verify(repository, never()).save(any());
    }

    @Test
    void getEntity_throwsResourceNotFoundWhenIdDoesNotExist() {
        UUID missingId = UUID.randomUUID();
        when(repository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getEntity(missingId))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining(missingId.toString());
    }
}
