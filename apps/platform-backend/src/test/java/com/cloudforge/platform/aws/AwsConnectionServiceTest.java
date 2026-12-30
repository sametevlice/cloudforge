package com.cloudforge.platform.aws;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

    private SecretCryptoService cryptoService;
    private AwsConnectionService service;

    @BeforeEach
    void setUp() {
        cryptoService = new SecretCryptoService("unit-test-key");
        service = new AwsConnectionService(repository, identityClient, cryptoService);
    }

    @Test
    void connect_verifiesCredentialsEncryptsSecretAndMasksAccessKey() {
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

        ArgumentCaptor<AwsConnection> captor = ArgumentCaptor.forClass(AwsConnection.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getSecretAccessKey()).startsWith("enc:v1:");
        assertThat(cryptoService.decrypt(captor.getValue().getSecretAccessKey()))
            .isEqualTo("wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY");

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
