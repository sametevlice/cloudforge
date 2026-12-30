package com.cloudforge.platform.aws;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ConnectAwsRequest(
    @NotBlank @Size(max = 50) String region,
    @NotBlank @Size(max = 128) String accessKeyId,
    @NotBlank @Size(max = 256) String secretAccessKey
) {
}
