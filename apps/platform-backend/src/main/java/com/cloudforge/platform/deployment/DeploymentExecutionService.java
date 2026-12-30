package com.cloudforge.platform.deployment;

import com.cloudforge.platform.aws.AwsConnection;
import com.cloudforge.platform.aws.AwsConnectionRepository;
import com.cloudforge.platform.aws.AwsDirectDeploymentOrchestrator;
import com.cloudforge.platform.common.ResourceNotFoundException;
import com.cloudforge.platform.integration.DeploymentOrchestrator;
import com.cloudforge.platform.integration.DeploymentTriggerResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
public class DeploymentExecutionService {

    private final DeploymentRepository repository;
    private final DeploymentEventService eventService;
    private final DeploymentOrchestrator orchestrator;
    private final AwsConnectionRepository awsConnectionRepository;
    private final AwsDirectDeploymentOrchestrator awsDirectOrchestrator;

    public DeploymentExecutionService(
        DeploymentRepository repository,
        DeploymentEventService eventService,
        DeploymentOrchestrator orchestrator,
        AwsConnectionRepository awsConnectionRepository,
        AwsDirectDeploymentOrchestrator awsDirectOrchestrator
    ) {
        this.repository = repository;
        this.eventService = eventService;
        this.orchestrator = orchestrator;
        this.awsConnectionRepository = awsConnectionRepository;
        this.awsDirectOrchestrator = awsDirectOrchestrator;
    }

    @Transactional
    public void execute(UUID deploymentId) {

        Deployment deployment = repository
            .findById(deploymentId)
            .orElseThrow(() ->
                new ResourceNotFoundException(
                    "Deployment not found: "
                        + deploymentId
                )
            );

        try {
            deployment.markRunning();

            eventService.record(
                deployment,
                DeploymentEventType.STARTED,
                "Deployment execution started."
            );

            Optional<AwsConnection> awsConn = awsConnectionRepository.findTopByOrderByUpdatedAtDesc();
            if (awsConn.isPresent() && awsConn.get().isProvisioned()) {
                String message = awsDirectOrchestrator.deploy(deployment, awsConn.get());
                deployment.markSucceeded();
                eventService.record(
                    deployment,
                    DeploymentEventType.SUCCEEDED,
                    message
                );
                return;
            }

            DeploymentTriggerResult result =
                orchestrator.trigger(deployment);

            eventService.record(
                deployment,
                DeploymentEventType.JENKINS_TRIGGERED,
                result.message()
            );

            if (result.completedImmediately()) {
                deployment.markSucceeded();

                eventService.record(
                    deployment,
                    DeploymentEventType.SUCCEEDED,
                    result.message()
                );
            }

        } catch (Exception exception) {

            deployment.markFailed(
                exception.getMessage()
            );

            eventService.record(
                deployment,
                DeploymentEventType.FAILED,
                exception.getMessage()
            );
        }
    }
}
