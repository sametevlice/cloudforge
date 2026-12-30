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

    public UUID getId() {
        return id;
    }

    public String getAwsRegion() {
        return awsRegion;
    }

    public String getAccessKeyId() {
        return accessKeyId;
    }

    public String getAccountId() {
        return accountId;
    }

    public String getCallerArn() {
        return callerArn;
    }

    public Instant getConnectedAt() {
        return connectedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
