package com.cloudforge.platform.aws;

public interface AwsIdentityClient {
    AwsCallerIdentity verifyCredentials(String region, String accessKeyId, String secretAccessKey);

    record AwsCallerIdentity(String accountId, String arn) {
    }
}
