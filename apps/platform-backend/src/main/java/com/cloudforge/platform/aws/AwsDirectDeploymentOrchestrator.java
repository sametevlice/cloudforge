package com.cloudforge.platform.aws;

import com.cloudforge.platform.deployment.Deployment;
import com.cloudforge.platform.deployment.DeploymentEventService;
import com.cloudforge.platform.deployment.DeploymentEventType;
import com.cloudforge.platform.deployment.DeploymentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.IpPermission;
import software.amazon.awssdk.services.ec2.model.UserIdGroupPair;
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
import software.amazon.awssdk.services.elasticloadbalancingv2.ElasticLoadBalancingV2Client;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.Action;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ActionTypeEnum;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.Matcher;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ProtocolEnum;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetTypeEnum;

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
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Service
public class AwsDirectDeploymentOrchestrator {

    private static final int DEFAULT_PORT = 8080;
    private static final Pattern EXPOSE_PATTERN = Pattern.compile("(?im)^\\s*EXPOSE\\s+(\\d+)");

    private final DeploymentRepository deploymentRepository;
    private final DeploymentEventService eventService;
    private final SecretCryptoService cryptoService;
    private final TransactionTemplate transactionTemplate;

    public AwsDirectDeploymentOrchestrator(
        DeploymentRepository deploymentRepository,
        DeploymentEventService eventService,
        SecretCryptoService cryptoService,
        TransactionTemplate transactionTemplate
    ) {
        this.deploymentRepository = deploymentRepository;
        this.eventService = eventService;
        this.cryptoService = cryptoService;
        this.transactionTemplate = transactionTemplate;
    }

    public String deploy(
        UUID deploymentId,
        String rawAppName,
        String repositoryUrl,
        String defaultBranch,
        String imageTag,
        AwsConnection conn
    ) {
        Region region = Region.of(conn.getAwsRegion());
        StaticCredentialsProvider creds = StaticCredentialsProvider.create(
            AwsBasicCredentials.create(
                conn.getAccessKeyId(),
                cryptoService.decrypt(conn.getSecretAccessKey())
            )
        );

        String fullImageUri = conn.getEcrRepositoryUri() + ":" + imageTag;
        String appName = sanitizeName(rawAppName);
        String serviceName = appName + "-svc";

        try (
            EcrClient ecr = EcrClient.builder().region(region).credentialsProvider(creds).build();
            EcsClient ecs = EcsClient.builder().region(region).credentialsProvider(creds).build();
            Ec2Client ec2 = Ec2Client.builder().region(region).credentialsProvider(creds).build();
            ElasticLoadBalancingV2Client elbv2 = ElasticLoadBalancingV2Client.builder()
                .region(region).credentialsProvider(creds).build()
        ) {
            int containerPort = ensureImageInEcr(
                deploymentId, repositoryUrl, defaultBranch, conn, ecr, imageTag, fullImageUri
            );

            String targetGroupArn = ensurePortRouting(ec2, elbv2, conn, containerPort);
            String previousTaskDef = findCurrentTaskDefinition(ecs, conn.getEcsClusterArn(), serviceName);
            String newTaskDefArn = registerTaskDefinition(ecs, conn, appName, fullImageUri, imageTag, containerPort);

            transactionTemplate.executeWithoutResult(status -> {
                Deployment d = deploymentRepository.findById(deploymentId).orElseThrow();
                d.updateTaskDefinitions(previousTaskDef, newTaskDefArn);
                eventService.record(
                    d,
                    DeploymentEventType.JENKINS_TRIGGERED,
                    "Updating AWS ECS service " + serviceName + " (port " + containerPort + ") with image " + imageTag
                );
            });

            createOrUpdateService(ecs, conn, serviceName, newTaskDefArn, targetGroupArn, containerPort);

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
                            + ". Automatically rolled back to " + previousTaskDef
                    );
                }
                throw new IllegalStateException(
                    "ECS task failed to become healthy on http://" + conn.getAlbDnsName()
                );
            }

            return "Deployed to AWS ECS (port " + containerPort + ") · Live at http://" + conn.getAlbDnsName();
        }
    }

    static int detectExposedPort(String dockerfileContent) {
        if (dockerfileContent == null) {
            return DEFAULT_PORT;
        }
        var matcher = EXPOSE_PATTERN.matcher(dockerfileContent);
        if (matcher.find()) {
            try {
                int parsed = Integer.parseInt(matcher.group(1));
                if (parsed > 0 && parsed <= 65535) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
                return DEFAULT_PORT;
            }
        }
        return DEFAULT_PORT;
    }

    private void recordStep(UUID deploymentId, DeploymentEventType type, String message) {
        transactionTemplate.executeWithoutResult(status -> {
            Deployment d = deploymentRepository.findById(deploymentId).orElseThrow();
            eventService.record(d, type, message);
        });
    }

    private int ensureImageInEcr(
        UUID deploymentId,
        String repositoryUrl,
        String defaultBranch,
        AwsConnection conn,
        EcrClient ecr,
        String imageTag,
        String fullImageUri
    ) {
        int detectedPort = DEFAULT_PORT;
        boolean exists = imageExists(ecr, conn.getEcrRepositoryName(), imageTag);

        Path buildDir = null;
        try {
            buildDir = Files.createTempDirectory("cloudforge-build-");
            recordStep(
                deploymentId,
                DeploymentEventType.STARTED,
                "Cloning " + repositoryUrl + " to inspect Dockerfile" + (exists ? "..." : " and build image...")
            );

            runCmd(
                List.of("git", "clone", "--depth", "1", "--branch", defaultBranch, repositoryUrl, buildDir.toString()),
                null,
                120
            );

            if (imageTag.matches("^[0-9a-fA-F]{7,40}$")) {
                runCmdAllowFail(List.of("git", "-C", buildDir.toString(), "fetch", "--depth", "1", "origin", imageTag), 60);
                runCmdAllowFail(List.of("git", "-C", buildDir.toString(), "checkout", imageTag), 30);
            }

            Path dockerfile = buildDir.resolve("Dockerfile");
            if (!Files.exists(dockerfile)) {
                throw new IllegalStateException("Repository does not contain a Dockerfile at root.");
            }
            detectedPort = detectExposedPort(Files.readString(dockerfile));

            if (!exists) {
                recordStep(
                    deploymentId,
                    DeploymentEventType.STARTED,
                    "Building linux/amd64 image (port " + detectedPort + ") and pushing to ECR..."
                );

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
            }
            return detectedPort;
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

    private String ensurePortRouting(
        Ec2Client ec2,
        ElasticLoadBalancingV2Client elbv2,
        AwsConnection conn,
        int port
    ) {
        if (port == DEFAULT_PORT) {
            return conn.getTargetGroupArn();
        }

        // Allow custom container port from ALB security group
        try {
            ec2.authorizeSecurityGroupIngress(r -> r.groupId(conn.getEcsSecurityGroupId()).ipPermissions(
                IpPermission.builder()
                    .ipProtocol("tcp")
                    .fromPort(port)
                    .toPort(port)
                    .userIdGroupPairs(UserIdGroupPair.builder().groupId(conn.getAlbSecurityGroupId()).build())
                    .build()
            ));
        } catch (Exception ignored) {
            // Rule may already exist
        }

        String tgName = "cloudforge-tg-" + port;
        String tgArn;
        try {
            tgArn = elbv2.describeTargetGroups(r -> r.names(tgName)).targetGroups().get(0).targetGroupArn();
        } catch (Exception ignored) {
            tgArn = elbv2.createTargetGroup(r -> r
                .name(tgName)
                .port(port)
                .protocol(ProtocolEnum.HTTP)
                .vpcId(conn.getVpcId())
                .targetType(TargetTypeEnum.IP)
                .healthCheckPath("/")
                .healthCheckIntervalSeconds(15)
                .healthCheckTimeoutSeconds(5)
                .healthyThresholdCount(2)
                .unhealthyThresholdCount(3)
                .matcher(Matcher.builder().httpCode("200-399").build())
            ).targetGroups().get(0).targetGroupArn();
        }

        String finalTgArn = tgArn;
        elbv2.modifyListener(r -> r
            .listenerArn(conn.getListenerArn())
            .defaultActions(Action.builder().type(ActionTypeEnum.FORWARD).targetGroupArn(finalTgArn).build())
        );

        return tgArn;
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
        String imageTag,
        int containerPort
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
                    .containerPort(containerPort)
                    .hostPort(containerPort)
                    .protocol(TransportProtocol.TCP)
                    .build())
                .environment(
                    KeyValuePair.builder().name("PORT").value(String.valueOf(containerPort)).build(),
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
        String taskDefArn,
        String targetGroupArn,
        int containerPort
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
                    .targetGroupArn(targetGroupArn)
                    .containerName("app")
                    .containerPort(containerPort)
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
        String baseUrl = "http://" + conn.getAlbDnsName();

        for (int i = 0; i < 36; i++) {
            try {
                var svc = ecs.describeServices(r -> r.cluster(conn.getEcsClusterArn()).services(serviceName))
                    .services().get(0);
                if (svc.runningCount() >= 1) {
                    if (isUrlOk(http, baseUrl + "/actuator/health") || isUrlOk(http, baseUrl + "/")) {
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

    private boolean isUrlOk(HttpClient http, String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            return resp.statusCode() >= 200 && resp.statusCode() < 400;
        } catch (Exception ignored) {
            return false;
        }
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
