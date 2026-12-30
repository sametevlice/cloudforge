package com.cloudforge.platform.aws;

import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;
import software.amazon.awssdk.services.sts.model.StsException;

@Component
public class SdkAwsIdentityClient implements AwsIdentityClient {

    @Override
    public AwsCallerIdentity verifyCredentials(String region, String accessKeyId, String secretAccessKey) {
        try (StsClient sts = StsClient.builder()
            .region(Region.of(region))
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKeyId, secretAccessKey))
            )
            .build()) {
            GetCallerIdentityResponse response = sts.getCallerIdentity();
            return new AwsCallerIdentity(response.account(), response.arn());
        } catch (StsException ex) {
            throw new IllegalArgumentException(
                "AWS credentials could not be verified: " + ex.awsErrorDetails().errorMessage()
            );
        } catch (Exception ex) {
            throw new IllegalArgumentException(
                "AWS connection failed for region " + region + ": " + ex.getMessage()
            );
        }
    }
}
