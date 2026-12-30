package com.cloudforge.platform.aws;

import com.cloudforge.platform.deployment.Deployment;
import com.cloudforge.platform.deployment.DeploymentEventService;
import com.cloudforge.platform.deployment.DeploymentEventType;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ecr.EcrClient;
import software.amazon.awssdk.services.ecr.model.ImageIdentifier;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.AssignPublicIp;
import software.amazon.awssdk.services.ecs.model.AwsVpcConfiguration;
import software.amazon.awssdk.services.ecs.model.Compatibility;
import software.amazon.awssdk.services.ecs.model.ContainerDefinition;
import software.amazon.awssdk.services.ecs.model.KeyValuePair;
import software.amazon.awssdk.services.ecs.model.LaunchType;
import software.amazon.awssdk.services.ecs.model.LoadBalancer;
import software.amazon.awssdk.services.ecs.model.LogConfiguration;
import software.amazon.awssdk.services.ecs.model.LogDriver;
import software.amazon.awssdk.services.ecs.model.NetworkConfiguration;
import software.amazon.awssdk.services.ecs.model.NetworkMode;
import software.amazon.awssdk.services.ecs.model.PortMapping;
import software.amazon.awssdk.services.ecs.model.ServiceNotFoundException;
import software.amazon.awssdk.services.ecs.model.TransportProtocol;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class AwsDirectDeploymentOrchestrator {

    private final DeploymentEventService eventService;

    public AwsDirectDeploymentOrchestrator(DeploymentEventService eventService) {
        this.eventService = eventService;
    }

    public String deploy(Deployment deployment, AwsConnection conn) {
        Region region = Region.of(conn.getAwsRegion());
        StaticCredentialsProvider creds = StaticCredentialsProvider.create(
            AwsBasicCredentials.create(conn.getAccessKeyId(), conn.getSecretAccessKey())
        );

        String imageTag = deployment.getImageTag();
        String fullImageUri = conn.getEcrRepositoryUri() + ":" + imageTag;
        String appName = sanitizeName(deployment.getApplication().getName());
        String serviceName = appName + "-svc";

        try (
            EcrClient ecr = EcrClient.builder().region(region).credentialsProvider(creds).build();
            EcsClient ecs = EcsClient.builder().region(region).credentialsProvider(creds).build()
        ) {
            ensureImageInEcr(deployment, conn, ecr, imageTag, fullImageUri);

            String previousTaskDef = findCurrentTaskDefinition(ecs, conn.getEcsClusterArn(), serviceName);
            String newTaskDefArn = registerTaskDefinition(ecs, conn, appName, fullImageUri, imageTag);
            deployment.updateTaskDefinitions(previousTaskDef, newTaskDefArn);

            eventService.record(
                deployment,
                DeploymentEventType.JENKINS_TRIGGERED,
                "Updating AWS ECS service " + serviceName + " with image " + imageTag
            );

            createOrUpdateService(ecs, conn, serviceName, newTaskDefArn);

            boolean healthy = waitForHealthy(ecs, conn, serviceName);
            if (!healthy) {
                if (previousTaskDef != null) {
                    ecs.updateService(r -> r
                        .cluster(conn.getEcsClusterArn())
                        .service(serviceName)
                        .taskDefinition(previousTaskDef)
                    );
                    throw new IllegalStateException(
                        "Health check failed on http://" + conn.getAlbDnsName()
                            + "/actuator/health. Automatically rolled back to " + previousTaskDef
                    );
                }
                throw new IllegalStateException(
                    "ECS task failed to become healthy on http://" + conn.getAlbDnsName() + "/actuator/health"
                );
            }

            return "Deployed to AWS ECS · Live at http://" + conn.getAlbDnsName();
        }
    }

    private void ensureImageInEcr(
        Deployment deployment,
        AwsConnection conn,
        EcrClient ecr,
        String imageTag,
        String fullImageUri
    ) {
        if (imageExists(ecr, conn.getEcrRepositoryName(), imageTag)) {
            return;
        }

        eventService.record(
            deployment,
            DeploymentEventType.STARTED,
            "Building Docker image from " + deployment.getApplication().getRepositoryUrl() + " and pushing to ECR..."
        );

        Path buildDir = null;
        try {
            buildDir = Files.createTempDirectory("cloudforge-build-");
            runCmd(
                List.of("git", "clone", "--depth", "1", "--branch",
                    deployment.getApplication().getDefaultBranch(),
                    deployment.getApplication().getRepositoryUrl(), buildDir.toString()),
                null,
                120
            );

            // Try checking out exact commit if imageTag is a commit SHA
            if (imageTag.matches("^[0-9a-fA-F]{7,40}$")) {
                runCmdAllowFail(List.of("git", "-C", buildDir.toString(), "fetch", "--depth", "1", "origin", imageTag), 60);
                runCmdAllowFail(List.of("git", "-C", buildDir.toString(), "checkout", imageTag), 30);
            }

            if (!Files.exists(buildDir.resolve("Dockerfile"))) {
                throw new IllegalStateException("Repository does not contain a Dockerfile at root.");
            }

            String authToken = ecr.getAuthorizationToken().authorizationData().get(0).authorizationToken();
            String decoded = new String(Base64.getDecoder().decode(authToken), StandardCharsets.UTF_8);
            String password = decoded.split(":", 2)[1];
            String registryHost = conn.getEcrRepositoryUri().split("/")[0];

            runCmdWithStdin(
                List.of("docker", "login", "--username", "AWS", "--password-stdin", registryHost),
                password,
                30
            );
            runCmd(
                List.of("docker", "build", "--platform", "linux/amd64", "-t", fullImageUri, buildDir.toString()),
                null,
                300
            );
            runCmd(List.of("docker", "push", fullImageUri), null, 300);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Docker build/push failed: " + ex.getMessage(), ex);
        } finally {
            if (buildDir != null) {
                runCmdAllowFail(List.of("rm", "-rf", buildDir.toString()), 30);
            }
        }
    }

    private boolean imageExists(EcrClient ecr, String repoName, String imageTag) {
        try {
            ecr.describeImages(r -> r
                .repositoryName(repoName)
                .imageIds(ImageIdentifier.builder().imageTag(imageTag).build())
            );
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private String findCurrentTaskDefinition(EcsClient ecs, String clusterArn, String serviceName) {
        try {
            var services = ecs.describeServices(r -> r.cluster(clusterArn).services(serviceName)).services();
            if (services.isEmpty() || "INACTIVE".equalsIgnoreCase(services.get(0).status())) {
                return null;
            }
            return services.get(0).taskDefinition();
        } catch (ServiceNotFoundException ignored) {
            return null;
        }
    }

    private String registerTaskDefinition(
        EcsClient ecs,
        AwsConnection conn,
        String appName,
        String fullImageUri,
        String imageTag
    ) {
        return ecs.registerTaskDefinition(r -> r
            .family("cloudforge-" + appName)
            .networkMode(NetworkMode.AWSVPC)
            .requiresCompatibilities(Compatibility.FARGATE)
            .cpu("256")
            .memory("512")
            .executionRoleArn(conn.getEcsExecutionRoleArn())
            .containerDefinitions(ContainerDefinition.builder()
                .name("app")
                .image(fullImageUri)
                .essential(true)
                .portMappings(PortMapping.builder()
                    .containerPort(8080)
                    .hostPort(8080)
                    .protocol(TransportProtocol.TCP)
                    .build())
                .environment(
                    KeyValuePair.builder().name("PORT").value("8080").build(),
                    KeyValuePair.builder().name("APP_VERSION").value(imageTag).build(),
                    KeyValuePair.builder().name("GIT_COMMIT").value(imageTag).build()
                )
                .logConfiguration(LogConfiguration.builder()
                    .logDriver(LogDriver.AWSLOGS)
                    .options(Map.of(
                        "awslogs-group", conn.getLogGroupName(),
                        "awslogs-region", conn.getAwsRegion(),
                        "awslogs-stream-prefix", appName
                    ))
                    .build())
                .build())
        ).taskDefinition().taskDefinitionArn();
    }

    private void createOrUpdateService(
        EcsClient ecs,
        AwsConnection conn,
        String serviceName,
        String taskDefArn
    ) {
        List<String> subnets = Arrays.asList(conn.getSubnetIds().split(","));
        NetworkConfiguration netConfig = NetworkConfiguration.builder()
            .awsvpcConfiguration(AwsVpcConfiguration.builder()
                .subnets(subnets)
                .securityGroups(conn.getEcsSecurityGroupId())
                .assignPublicIp(AssignPublicIp.ENABLED)
                .build())
            .build();

        String existing = findCurrentTaskDefinition(ecs, conn.getEcsClusterArn(), serviceName);
        if (existing == null) {
            ecs.createService(r -> r
                .cluster(conn.getEcsClusterArn())
                .serviceName(serviceName)
                .taskDefinition(taskDefArn)
                .desiredCount(1)
                .launchType(LaunchType.FARGATE)
                .networkConfiguration(netConfig)
                .loadBalancers(LoadBalancer.builder()
                    .targetGroupArn(conn.getTargetGroupArn())
                    .containerName("app")
                    .containerPort(8080)
                    .build())
            );
        } else {
            ecs.updateService(r -> r
                .cluster(conn.getEcsClusterArn())
                .service(serviceName)
                .taskDefinition(taskDefArn)
                .desiredCount(1)
                .networkConfiguration(netConfig)
                .forceNewDeployment(true)
            );
        }
    }

    private boolean waitForHealthy(EcsClient ecs, AwsConnection conn, String serviceName) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        String healthUrl = "http://" + conn.getAlbDnsName() + "/actuator/health";

        for (int i = 0; i < 36; i++) {
            try {
                var svc = ecs.describeServices(r -> r.cluster(conn.getEcsClusterArn()).services(serviceName))
                    .services().get(0);
                if (svc.runningCount() >= 1) {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(healthUrl))
                        .timeout(Duration.ofSeconds(5))
                        .GET()
                        .build();
                    HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
                    if (resp.statusCode() == 200) {
                        return true;
                    }
                }
            } catch (Exception ignored) {
                // Keep polling while ECS/ALB warms up
            }
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private String sanitizeName(String name) {
        return name.toLowerCase().replaceAll("[^a-z0-9-]", "-").replaceAll("-+", "-");
    }

    private void runCmd(List<String> command, String stdin, int timeoutSeconds) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        if (stdin != null) {
            try (OutputStream os = process.getOutputStream()) {
                os.write(stdin.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        }
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                out.append(line).append('\n');
            }
        }
        boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            throw new IllegalStateException("Command timed out: " + String.join(" ", command));
        }
        if (process.exitValue() != 0) {
            throw new IllegalStateException("Command failed (" + process.exitValue() + "): " + out);
        }
    }

    private void runCmdWithStdin(List<String> command, String stdin, int timeoutSeconds) throws Exception {
        runCmd(command, stdin, timeoutSeconds);
    }

    private void runCmdAllowFail(List<String> command, int timeoutSeconds) {
        try {
            runCmd(command, null, timeoutSeconds);
        } catch (Exception ignored) {
            // Optional step
        }
    }
}
