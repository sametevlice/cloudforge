package com.cloudforge.platform.deployment;

import com.cloudforge.platform.application.ApplicationService;
import com.cloudforge.platform.application.CloudApplication;
import com.cloudforge.platform.common.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeploymentServiceTest {

    @Mock
    private DeploymentRepository repository;

    @Mock
    private ApplicationService applicationService;

    @Mock
    private DeploymentEventService eventService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private DeploymentService service;

    @BeforeEach
    void setUp() {
        service = new DeploymentService(
            repository,
            applicationService,
            eventService,
            eventPublisher
        );
    }

    @Test
    void create_savesDeploymentRecordsRequestedEventAndPublishesTrigger() {
        UUID appId = UUID.randomUUID();
        CloudApplication application = new CloudApplication(
            "demo-app",
            "https://github.com/sametevlice/cloudforge",
            "main"
        );
        CreateDeploymentRequest request = new CreateDeploymentRequest(
            DeploymentEnvironment.DEVELOPMENT,
            "  ce6247a23eccef67cddeb5bc22c86f05f42297be  "
        );

        when(applicationService.getEntity(appId)).thenReturn(application);
        when(repository.save(any(Deployment.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        DeploymentResponse response = service.create(appId, request);

        assertThat(response.environment()).isEqualTo(DeploymentEnvironment.DEVELOPMENT);
        assertThat(response.imageTag()).isEqualTo("ce6247a23eccef67cddeb5bc22c86f05f42297be");
        assertThat(response.status()).isEqualTo(DeploymentStatus.QUEUED);

        verify(eventService).record(
            any(Deployment.class),
            eq(DeploymentEventType.REQUESTED),
            eq("Deployment requested.")
        );
        verify(eventPublisher).publishEvent(any(DeploymentRequestedEvent.class));
    }

    @Test
    void findById_throwsResourceNotFoundWhenDeploymentMissing() {
        UUID missingId = UUID.randomUUID();
        when(repository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(missingId))
            .isInstanceOf(ResourceNotFoundException.class)
            .hasMessageContaining(missingId.toString());
    }
}
