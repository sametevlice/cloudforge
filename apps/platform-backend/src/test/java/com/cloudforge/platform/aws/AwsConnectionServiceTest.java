package com.cloudforge.platform.aws;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AwsConnectionServiceTest {

    @Mock
    private AwsConnectionRepository repository;

    @Mock
    private AwsIdentityClient identityClient;

    private AwsConnectionService service;

    @BeforeEach
    void setUp() {
        service = new AwsConnectionService(repository, identityClient);
    }

    @Test
    void connect_verifiesCredentialsSavesAndMasksAccessKey() {
        ConnectAwsRequest request = new ConnectAwsRequest(
            "  eu-central-1  ",
            "  AKIAIOSFODNN7EXAMPLE  ",
            "  wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY  "
        );

        when(identityClient.verifyCredentials(
            "eu-central-1",
            "AKIAIOSFODNN7EXAMPLE",
            "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY"
        )).thenReturn(new AwsIdentityClient.AwsCallerIdentity(
            "692539599232",
            "arn:aws:iam::692539599232:user/cloudforge-admin"
        ));
        when(repository.findTopByOrderByUpdatedAtDesc()).thenReturn(Optional.empty());
        when(repository.save(any(AwsConnection.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        AwsConnectionResponse response = service.connect(request);

        assertThat(response.connected()).isTrue();
        assertThat(response.region()).isEqualTo("eu-central-1");
        assertThat(response.accountId()).isEqualTo("692539599232");
        assertThat(response.callerArn()).isEqualTo("arn:aws:iam::692539599232:user/cloudforge-admin");
        assertThat(response.maskedAccessKeyId()).endsWith("MPLE");
        assertThat(response.maskedAccessKeyId()).doesNotContain("AKIA");
    }

    @Test
    void connect_doesNotSaveWhenVerificationFails() {
        ConnectAwsRequest request = new ConnectAwsRequest("eu-central-1", "AKIAINVALID", "badsecret");

        when(identityClient.verifyCredentials("eu-central-1", "AKIAINVALID", "badsecret"))
            .thenThrow(new IllegalArgumentException("AWS credentials could not be verified"));

        assertThatThrownBy(() -> service.connect(request))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("verified");

        verify(repository, never()).save(any());
    }

    @Test
    void disconnect_clearsStoredConnection() {
        AwsConnectionResponse response = service.disconnect();

        verify(repository).deleteAll();
        assertThat(response.connected()).isFalse();
    }
}
