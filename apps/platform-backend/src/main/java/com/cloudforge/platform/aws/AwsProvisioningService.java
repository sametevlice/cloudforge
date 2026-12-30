package com.cloudforge.platform.aws;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudwatchlogs.CloudWatchLogsClient;
import software.amazon.awssdk.services.cloudwatchlogs.model.ResourceAlreadyExistsException;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.IpPermission;
import software.amazon.awssdk.services.ec2.model.IpRange;
import software.amazon.awssdk.services.ec2.model.SecurityGroup;
import software.amazon.awssdk.services.ec2.model.Subnet;
import software.amazon.awssdk.services.ec2.model.UserIdGroupPair;
import software.amazon.awssdk.services.ec2.model.Vpc;
import software.amazon.awssdk.services.ecr.EcrClient;
import software.amazon.awssdk.services.ecr.model.RepositoryAlreadyExistsException;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.Cluster;
import software.amazon.awssdk.services.elasticloadbalancingv2.ElasticLoadBalancingV2Client;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.Action;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ActionTypeEnum;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.IpAddressType;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.LoadBalancer;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.LoadBalancerTypeEnum;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.Matcher;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.ProtocolEnum;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetGroup;
import software.amazon.awssdk.services.elasticloadbalancingv2.model.TargetTypeEnum;
import software.amazon.awssdk.services.iam.IamClient;
import software.amazon.awssdk.services.iam.model.EntityAlreadyExistsException;
import software.amazon.awssdk.services.iam.model.Role;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AwsProvisioningService {

    private static final String ECR_REPO_NAME = "cloudforge-apps";
    private static final String CLUSTER_NAME = "cloudforge-cluster";
    private static final String ALB_NAME = "cloudforge-alb";
    private static final String TG_NAME = "cloudforge-tg";
    private static final String ALB_SG_NAME = "cloudforge-alb-sg";
    private static final String ECS_SG_NAME = "cloudforge-ecs-sg";
    private static final String EXEC_ROLE_NAME = "cloudforge-ecs-execution-role";
    private static final String LOG_GROUP_NAME = "/cloudforge/apps";

    private final AwsConnectionRepository repository;
    private final SecretCryptoService cryptoService;

    public AwsProvisioningService(
        AwsConnectionRepository repository,
        SecretCryptoService cryptoService
    ) {
        this.repository = repository;
        this.cryptoService = cryptoService;
    }

    @Transactional
    public AwsConnectionResponse provision() {
        AwsConnection conn = repository.findTopByOrderByUpdatedAtDesc()
            .orElseThrow(() -> new IllegalStateException("Connect an AWS account first."));

        Region region = Region.of(conn.getAwsRegion());
        StaticCredentialsProvider creds = StaticCredentialsProvider.create(
            AwsBasicCredentials.create(conn.getAccessKeyId(), cryptoService.decrypt(conn.getSecretAccessKey()))
        );

        try (
            Ec2Client ec2 = Ec2Client.builder().region(region).credentialsProvider(creds).build();
            EcrClient ecr = EcrClient.builder().region(region).credentialsProvider(creds).build();
            EcsClient ecs = EcsClient.builder().region(region).credentialsProvider(creds).build();
            ElasticLoadBalancingV2Client elbv2 = ElasticLoadBalancingV2Client.builder().region(region).credentialsProvider(creds).build();
            IamClient iam = IamClient.builder().region(Region.AWS_GLOBAL).credentialsProvider(creds).build();
            CloudWatchLogsClient logs = CloudWatchLogsClient.builder().region(region).credentialsProvider(creds).build()
        ) {
            Vpc vpc = findDefaultVpc(ec2);
            List<String> subnetIds = findTwoAzSubnets(ec2, vpc.vpcId());

            String albSgId = ensureAlbSecurityGroup(ec2, vpc.vpcId());
            String ecsSgId = ensureEcsSecurityGroup(ec2, vpc.vpcId(), albSgId);
            String ecrUri = ensureEcrRepository(ecr);
            ensureLogGroup(logs);
            String roleArn = ensureExecutionRole(iam);
            String clusterArn = ensureEcsCluster(ecs);

            LoadBalancer alb = ensureAlb(elbv2, subnetIds, albSgId);
            TargetGroup tg = ensureTargetGroup(elbv2, vpc.vpcId());
            String listenerArn = ensureListener(elbv2, alb.loadBalancerArn(), tg.targetGroupArn());

            conn.markProvisioned(
                vpc.vpcId(),
                String.join(",", subnetIds),
                albSgId,
                ecsSgId,
                ECR_REPO_NAME,
                ecrUri,
                clusterArn,
                roleArn,
                alb.loadBalancerArn(),
                alb.dnsName(),
                tg.targetGroupArn(),
                listenerArn,
                LOG_GROUP_NAME
            );

            return AwsConnectionResponse.from(repository.save(conn));
        }
    }

    @Transactional
    public AwsConnectionResponse destroyRuntime() {
        AwsConnection conn = repository.findTopByOrderByUpdatedAtDesc()
            .orElseThrow(() -> new IllegalStateException("No AWS connection found."));

        Region region = Region.of(conn.getAwsRegion());
        StaticCredentialsProvider creds = StaticCredentialsProvider.create(
            AwsBasicCredentials.create(conn.getAccessKeyId(), cryptoService.decrypt(conn.getSecretAccessKey()))
        );

        try (
            Ec2Client ec2 = Ec2Client.builder().region(region).credentialsProvider(creds).build();
            EcrClient ecr = EcrClient.builder().region(region).credentialsProvider(creds).build();
            EcsClient ecs = EcsClient.builder().region(region).credentialsProvider(creds).build();
            ElasticLoadBalancingV2Client elbv2 = ElasticLoadBalancingV2Client.builder().region(region).credentialsProvider(creds).build();
            CloudWatchLogsClient logs = CloudWatchLogsClient.builder().region(region).credentialsProvider(creds).build()
        ) {
            deleteEcsServicesAndCluster(ecs, conn.getEcsClusterArn());
            safeDelete(() -> {
                if (conn.getListenerArn() != null) {
                    elbv2.deleteListener(r -> r.listenerArn(conn.getListenerArn()));
                }
            });
            safeDelete(() -> {
                if (conn.getAlbArn() != null) {
                    elbv2.deleteLoadBalancer(r -> r.loadBalancerArn(conn.getAlbArn()));
                }
            });
            safeDelete(() -> {
                if (conn.getTargetGroupArn() != null) {
                    elbv2.deleteTargetGroup(r -> r.targetGroupArn(conn.getTargetGroupArn()));
                }
            });
            safeDelete(() -> ecr.deleteRepository(r -> r.repositoryName(ECR_REPO_NAME).force(true)));
            safeDelete(() -> logs.deleteLogGroup(r -> r.logGroupName(LOG_GROUP_NAME)));

            // Security groups can take a few seconds while ALB ENIs detach
            if (conn.getEcsSecurityGroupId() != null || conn.getAlbSecurityGroupId() != null) {
                for (int attempt = 0; attempt < 5; attempt++) {
                    safeDelete(() -> {
                        if (conn.getEcsSecurityGroupId() != null) {
                            ec2.deleteSecurityGroup(r -> r.groupId(conn.getEcsSecurityGroupId()));
                        }
                    });
                    safeDelete(() -> {
                        if (conn.getAlbSecurityGroupId() != null) {
                            ec2.deleteSecurityGroup(r -> r.groupId(conn.getAlbSecurityGroupId()));
                        }
                    });
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
            }

            conn.clearRuntime();
            return AwsConnectionResponse.from(repository.save(conn));
        }
    }

    private Vpc findDefaultVpc(Ec2Client ec2) {
        List<Vpc> vpcs = ec2.describeVpcs(r -> r.filters(Filter.builder().name("isDefault").values("true").build())).vpcs();
        if (vpcs.isEmpty()) {
            vpcs = ec2.describeVpcs().vpcs();
        }
        if (vpcs.isEmpty()) {
            throw new IllegalStateException("No VPC found in region.");
        }
        return vpcs.get(0);
    }

    private List<String> findTwoAzSubnets(Ec2Client ec2, String vpcId) {
        List<Subnet> subnets = ec2.describeSubnets(r -> r.filters(
            Filter.builder().name("vpc-id").values(vpcId).build()
        )).subnets();
        Map<String, String> byAz = new LinkedHashMap<>();
        for (Subnet subnet : subnets) {
            byAz.putIfAbsent(subnet.availabilityZone(), subnet.subnetId());
        }
        List<String> selected = new ArrayList<>(byAz.values());
        if (selected.size() < 2) {
            throw new IllegalStateException("At least 2 Availability Zones with subnets are required for ALB.");
        }
        return selected.subList(0, 2);
    }

    private String ensureAlbSecurityGroup(Ec2Client ec2, String vpcId) {
        String existing = findSecurityGroup(ec2, vpcId, ALB_SG_NAME);
        if (existing != null) {
            return existing;
        }
        String sgId = ec2.createSecurityGroup(r -> r
            .groupName(ALB_SG_NAME)
            .description("CloudForge ALB HTTP access")
            .vpcId(vpcId)
        ).groupId();
        ec2.authorizeSecurityGroupIngress(r -> r.groupId(sgId).ipPermissions(
            IpPermission.builder()
                .ipProtocol("tcp")
                .fromPort(80)
                .toPort(80)
                .ipRanges(IpRange.builder().cidrIp("0.0.0.0/0").build())
                .build()
        ));
        return sgId;
    }

    private String ensureEcsSecurityGroup(Ec2Client ec2, String vpcId, String albSgId) {
        String existing = findSecurityGroup(ec2, vpcId, ECS_SG_NAME);
        if (existing != null) {
            return existing;
        }
        String sgId = ec2.createSecurityGroup(r -> r
            .groupName(ECS_SG_NAME)
            .description("CloudForge ECS tasks from ALB")
            .vpcId(vpcId)
        ).groupId();
        ec2.authorizeSecurityGroupIngress(r -> r.groupId(sgId).ipPermissions(
            IpPermission.builder()
                .ipProtocol("tcp")
                .fromPort(8080)
                .toPort(8080)
                .userIdGroupPairs(UserIdGroupPair.builder().groupId(albSgId).build())
                .build()
        ));
        return sgId;
    }

    private String findSecurityGroup(Ec2Client ec2, String vpcId, String groupName) {
        List<SecurityGroup> groups = ec2.describeSecurityGroups(r -> r.filters(
            Filter.builder().name("vpc-id").values(vpcId).build(),
            Filter.builder().name("group-name").values(groupName).build()
        )).securityGroups();
        return groups.isEmpty() ? null : groups.get(0).groupId();
    }

    private String ensureEcrRepository(EcrClient ecr) {
        try {
            return ecr.createRepository(r -> r.repositoryName(ECR_REPO_NAME))
                .repository()
                .repositoryUri();
        } catch (RepositoryAlreadyExistsException ex) {
            return ecr.describeRepositories(r -> r.repositoryNames(ECR_REPO_NAME))
                .repositories()
                .get(0)
                .repositoryUri();
        }
    }

    private void ensureLogGroup(CloudWatchLogsClient logs) {
        try {
            logs.createLogGroup(r -> r.logGroupName(LOG_GROUP_NAME));
        } catch (ResourceAlreadyExistsException ignored) {
            // Already exists
        }
    }

    private String ensureExecutionRole(IamClient iam) {
        String trustPolicy = """
            {
              "Version": "2012-10-17",
              "Statement": [
                {
                  "Effect": "Allow",
                  "Principal": { "Service": "ecs-tasks.amazonaws.com" },
                  "Action": "sts:AssumeRole"
                }
              ]
            }
            """;
        try {
            Role role = iam.createRole(r -> r
                .roleName(EXEC_ROLE_NAME)
                .assumeRolePolicyDocument(trustPolicy)
            ).role();
            iam.attachRolePolicy(r -> r
                .roleName(EXEC_ROLE_NAME)
                .policyArn("arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy")
            );
            return role.arn();
        } catch (EntityAlreadyExistsException ex) {
            return iam.getRole(r -> r.roleName(EXEC_ROLE_NAME)).role().arn();
        }
    }

    private String ensureEcsCluster(EcsClient ecs) {
        Cluster cluster = ecs.createCluster(r -> r.clusterName(CLUSTER_NAME)).cluster();
        return cluster.clusterArn();
    }

    private LoadBalancer ensureAlb(ElasticLoadBalancingV2Client elbv2, List<String> subnetIds, String albSgId) {
        try {
            return elbv2.describeLoadBalancers(r -> r.names(ALB_NAME)).loadBalancers().get(0);
        } catch (Exception ignored) {
            return elbv2.createLoadBalancer(r -> r
                .name(ALB_NAME)
                .subnets(subnetIds)
                .securityGroups(albSgId)
                .type(LoadBalancerTypeEnum.APPLICATION)
                .ipAddressType(IpAddressType.IPV4)
            ).loadBalancers().get(0);
        }
    }

    private TargetGroup ensureTargetGroup(ElasticLoadBalancingV2Client elbv2, String vpcId) {
        try {
            return elbv2.describeTargetGroups(r -> r.names(TG_NAME)).targetGroups().get(0);
        } catch (Exception ignored) {
            return elbv2.createTargetGroup(r -> r
                .name(TG_NAME)
                .port(8080)
                .protocol(ProtocolEnum.HTTP)
                .vpcId(vpcId)
                .targetType(TargetTypeEnum.IP)
                .healthCheckPath("/actuator/health")
                .healthCheckIntervalSeconds(15)
                .healthCheckTimeoutSeconds(5)
                .healthyThresholdCount(2)
                .unhealthyThresholdCount(3)
                .matcher(Matcher.builder().httpCode("200").build())
            ).targetGroups().get(0);
        }
    }

    private String ensureListener(ElasticLoadBalancingV2Client elbv2, String albArn, String tgArn) {
        var existing = elbv2.describeListeners(r -> r.loadBalancerArn(albArn)).listeners();
        if (!existing.isEmpty()) {
            return existing.get(0).listenerArn();
        }
        return elbv2.createListener(r -> r
            .loadBalancerArn(albArn)
            .port(80)
            .protocol(ProtocolEnum.HTTP)
            .defaultActions(Action.builder().type(ActionTypeEnum.FORWARD).targetGroupArn(tgArn).build())
        ).listeners().get(0).listenerArn();
    }

    private void deleteEcsServicesAndCluster(EcsClient ecs, String clusterArn) {
        if (clusterArn == null) {
            return;
        }
        safeDelete(() -> {
            List<String> services = ecs.listServices(r -> r.cluster(clusterArn)).serviceArns();
            for (String svcArn : services) {
                safeDelete(() -> ecs.deleteService(r -> r.cluster(clusterArn).service(svcArn).force(true)));
            }
            if (!services.isEmpty()) {
                try { Thread.sleep(3000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }
            ecs.deleteCluster(r -> r.cluster(clusterArn));
        });
    }

    private void safeDelete(Runnable action) {
        try {
            action.run();
        } catch (Exception ignored) {
            // Best-effort cleanup
        }
    }
}
