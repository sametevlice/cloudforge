package com.cloudforge.platform.aws;

import java.time.Instant;

public record AwsConnectionResponse(
    boolean connected,
    String region,
    String maskedAccessKeyId,
    String accountId,
    String callerArn,
    Instant updatedAt,
    boolean provisioned,
    String ecrRepositoryUri,
    String ecsClusterArn,
    String albDnsName
) {
    public static AwsConnectionResponse disconnected() {
        return new AwsConnectionResponse(false, null, null, null, null, null, false, null, null, null);
    }

    public static AwsConnectionResponse from(AwsConnection connection) {
        return new AwsConnectionResponse(
            true,
            connection.getAwsRegion(),
            maskKey(connection.getAccessKeyId()),
            connection.getAccountId(),
            connection.getCallerArn(),
            connection.getUpdatedAt(),
            connection.isProvisioned(),
            connection.getEcrRepositoryUri(),
            connection.getEcsClusterArn(),
            connection.getAlbDnsName()
        );
    }

    private static String maskKey(String key) {
        if (key == null || key.length() <= 4) {
            return "****";
        }
        return "*".repeat(key.length() - 4) + key.substring(key.length() - 4);
    }
}
