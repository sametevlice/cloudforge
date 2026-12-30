package com.cloudforge.platform.deployment;

import com.cloudforge.platform.aws.AwsConnection;
import com.cloudforge.platform.aws.AwsConnectionRepository;
import com.cloudforge.platform.aws.AwsDirectDeploymentOrchestrator;
import com.cloudforge.platform.common.ResourceNotFoundException;
import com.cloudforge.platform.integration.DeploymentOrchestrator;
import com.cloudforge.platform.integration.DeploymentTriggerResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.UUID;

@Service
public class DeploymentExecutionService {

    private final DeploymentRepository repository;
    private final DeploymentEventService eventService;
    private final DeploymentOrchestrator orchestrator;
    private final AwsConnectionRepository awsConnectionRepository;
    private final AwsDirectDeploymentOrchestrator awsDirectOrchestrator;
    private final TransactionTemplate transactionTemplate;

    public DeploymentExecutionService(
        DeploymentRepository repository,
        DeploymentEventService eventService,
        DeploymentOrchestrator orchestrator,
        AwsConnectionRepository awsConnectionRepository,
        AwsDirectDeploymentOrchestrator awsDirectOrchestrator,
        TransactionTemplate transactionTemplate
    ) {
        this.repository = repository;
        this.eventService = eventService;
        this.orchestrator = orchestrator;
        this.awsConnectionRepository = awsConnectionRepository;
        this.awsDirectOrchestrator = awsDirectOrchestrator;
        this.transactionTemplate = transactionTemplate;
    }

    public void execute(UUID deploymentId) {
        DeploymentState state = transactionTemplate.execute(status -> {
            Deployment deployment = repository.findById(deploymentId)
                .orElseThrow(() -> new ResourceNotFoundException("Deployment not found: " + deploymentId));

            deployment.markRunning();
            eventService.record(deployment, DeploymentEventType.STARTED, "Deployment execution started.");

            Optional<AwsConnection> awsConn = awsConnectionRepository.findTopByOrderByUpdatedAtDesc();
            boolean useAws = awsConn.isPresent() && awsConn.get().isProvisioned();
            return new DeploymentState(
                deployment.getApplication().getName(),
                deployment.getApplication().getRepositoryUrl(),
                deployment.getApplication().getDefaultBranch(),
                deployment.getImageTag(),
                useAws ? awsConn.get() : null
            );
        });

        try {
            if (state != null && state.awsConnection() != null) {
                String message = awsDirectOrchestrator.deploy(
                    deploymentId,
                    state.appName(),
                    state.repositoryUrl(),
                    state.defaultBranch(),
                    state.imageTag(),
                    state.awsConnection()
                );

                transactionTemplate.executeWithoutResult(status -> {
                    Deployment deployment = repository.findById(deploymentId).orElseThrow();
                    deployment.markSucceeded();
                    eventService.record(deployment, DeploymentEventType.SUCCEEDED, message);
                });
                return;
            }

            DeploymentTriggerResult result = transactionTemplate.execute(status -> {
                Deployment deployment = repository.findById(deploymentId).orElseThrow();
                DeploymentTriggerResult triggerResult = orchestrator.trigger(deployment);
                eventService.record(deployment, DeploymentEventType.JENKINS_TRIGGERED, triggerResult.message());
                if (triggerResult.completedImmediately()) {
                    deployment.markSucceeded();
                    eventService.record(deployment, DeploymentEventType.SUCCEEDED, triggerResult.message());
                }
                return triggerResult;
            });
            if (result == null) {
                throw new IllegalStateException("Deployment trigger returned no result.");
            }
        } catch (Exception exception) {
            String errorMsg = exception.getMessage() != null
                ? exception.getMessage()
                : exception.getClass().getSimpleName();

            transactionTemplate.executeWithoutResult(status -> {
                Deployment deployment = repository.findById(deploymentId).orElseThrow();
                deployment.markFailed(errorMsg);
                eventService.record(deployment, DeploymentEventType.FAILED, errorMsg);
            });
        }
    }

    private record DeploymentState(
        String appName,
        String repositoryUrl,
        String defaultBranch,
        String imageTag,
        AwsConnection awsConnection
    ) {
    }
}
