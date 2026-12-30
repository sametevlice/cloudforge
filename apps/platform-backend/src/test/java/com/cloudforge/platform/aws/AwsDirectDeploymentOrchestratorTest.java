package com.cloudforge.platform.aws;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AwsDirectDeploymentOrchestratorTest {

    @Test
    void detectExposedPort_readsPortFromDockerfileOrFallsBackTo8080() {
        assertThat(AwsDirectDeploymentOrchestrator.detectExposedPort("FROM node:20\nEXPOSE 3000\n")).isEqualTo(3000);
        assertThat(AwsDirectDeploymentOrchestrator.detectExposedPort("FROM nginx:alpine\nEXPOSE 80\n")).isEqualTo(80);
        assertThat(AwsDirectDeploymentOrchestrator.detectExposedPort("FROM alpine\nCMD [\"echo\"]\n")).isEqualTo(8080);
        assertThat(AwsDirectDeploymentOrchestrator.detectExposedPort(null)).isEqualTo(8080);
    }
}
