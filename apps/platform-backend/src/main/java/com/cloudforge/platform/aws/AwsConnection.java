package com.cloudforge.platform.aws;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "aws_connections")
public class AwsConnection {

    @Id
    private UUID id;

    @Column(name = "aws_region", nullable = false, length = 50)
    private String awsRegion;

    @Column(name = "access_key_id", nullable = false, length = 128)
    private String accessKeyId;

    @Column(name = "secret_access_key", nullable = false, length = 256)
    private String secretAccessKey;

    @Column(name = "account_id", nullable = false, length = 32)
    private String accountId;

    @Column(name = "caller_arn", nullable = false, length = 512)
    private String callerArn;

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "provisioned", nullable = false)
    private boolean provisioned;

    @Column(name = "vpc_id", length = 64)
    private String vpcId;

    @Column(name = "subnet_ids", length = 512)
    private String subnetIds;

    @Column(name = "alb_security_group_id", length = 64)
    private String albSecurityGroupId;

    @Column(name = "ecs_security_group_id", length = 64)
    private String ecsSecurityGroupId;

    @Column(name = "ecr_repository_name", length = 128)
    private String ecrRepositoryName;

    @Column(name = "ecr_repository_uri", length = 512)
    private String ecrRepositoryUri;

    @Column(name = "ecs_cluster_arn", length = 512)
    private String ecsClusterArn;

    @Column(name = "ecs_execution_role_arn", length = 512)
    private String ecsExecutionRoleArn;

    @Column(name = "alb_arn", length = 512)
    private String albArn;

    @Column(name = "alb_dns_name", length = 512)
    private String albDnsName;

    @Column(name = "target_group_arn", length = 512)
    private String targetGroupArn;

    @Column(name = "listener_arn", length = 512)
    private String listenerArn;

    @Column(name = "log_group_name", length = 256)
    private String logGroupName;

    protected AwsConnection() {
    }

    public AwsConnection(
        String awsRegion,
        String accessKeyId,
        String secretAccessKey,
        String accountId,
        String callerArn
    ) {
        Instant now = Instant.now();
        this.id = UUID.randomUUID();
        this.awsRegion = awsRegion;
        this.accessKeyId = accessKeyId;
        this.secretAccessKey = secretAccessKey;
        this.accountId = accountId;
        this.callerArn = callerArn;
        this.connectedAt = now;
        this.updatedAt = now;
        this.provisioned = false;
    }

    public void updateCredentials(
        String awsRegion,
        String accessKeyId,
        String secretAccessKey,
        String accountId,
        String callerArn
    ) {
        this.awsRegion = awsRegion;
        this.accessKeyId = accessKeyId;
        this.secretAccessKey = secretAccessKey;
        this.accountId = accountId;
        this.callerArn = callerArn;
        this.updatedAt = Instant.now();
    }

    public void markProvisioned(
        String vpcId,
        String subnetIds,
        String albSecurityGroupId,
        String ecsSecurityGroupId,
        String ecrRepositoryName,
        String ecrRepositoryUri,
        String ecsClusterArn,
        String ecsExecutionRoleArn,
        String albArn,
        String albDnsName,
        String targetGroupArn,
        String listenerArn,
        String logGroupName
    ) {
        this.provisioned = true;
        this.vpcId = vpcId;
        this.subnetIds = subnetIds;
        this.albSecurityGroupId = albSecurityGroupId;
        this.ecsSecurityGroupId = ecsSecurityGroupId;
        this.ecrRepositoryName = ecrRepositoryName;
        this.ecrRepositoryUri = ecrRepositoryUri;
        this.ecsClusterArn = ecsClusterArn;
        this.ecsExecutionRoleArn = ecsExecutionRoleArn;
        this.albArn = albArn;
        this.albDnsName = albDnsName;
        this.targetGroupArn = targetGroupArn;
        this.listenerArn = listenerArn;
        this.logGroupName = logGroupName;
        this.updatedAt = Instant.now();
    }

    public void clearRuntime() {
        this.provisioned = false;
        this.vpcId = null;
        this.subnetIds = null;
        this.albSecurityGroupId = null;
        this.ecsSecurityGroupId = null;
        this.ecrRepositoryName = null;
        this.ecrRepositoryUri = null;
        this.ecsClusterArn = null;
        this.ecsExecutionRoleArn = null;
        this.albArn = null;
        this.albDnsName = null;
        this.targetGroupArn = null;
        this.listenerArn = null;
        this.logGroupName = null;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getAwsRegion() { return awsRegion; }
    public String getAccessKeyId() { return accessKeyId; }
    public String getSecretAccessKey() { return secretAccessKey; }
    public String getAccountId() { return accountId; }
    public String getCallerArn() { return callerArn; }
    public Instant getConnectedAt() { return connectedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public boolean isProvisioned() { return provisioned; }
    public String getVpcId() { return vpcId; }
    public String getSubnetIds() { return subnetIds; }
    public String getAlbSecurityGroupId() { return albSecurityGroupId; }
    public String getEcsSecurityGroupId() { return ecsSecurityGroupId; }
    public String getEcrRepositoryName() { return ecrRepositoryName; }
    public String getEcrRepositoryUri() { return ecrRepositoryUri; }
    public String getEcsClusterArn() { return ecsClusterArn; }
    public String getEcsExecutionRoleArn() { return ecsExecutionRoleArn; }
    public String getAlbArn() { return albArn; }
    public String getAlbDnsName() { return albDnsName; }
    public String getTargetGroupArn() { return targetGroupArn; }
    public String getListenerArn() { return listenerArn; }
    public String getLogGroupName() { return logGroupName; }
}
