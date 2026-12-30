package com.cloudforge.platform.aws;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AwsConnectionService {

    private final AwsConnectionRepository repository;
    private final AwsIdentityClient identityClient;
    private final SecretCryptoService cryptoService;

    public AwsConnectionService(
        AwsConnectionRepository repository,
        AwsIdentityClient identityClient,
        SecretCryptoService cryptoService
    ) {
        this.repository = repository;
        this.identityClient = identityClient;
        this.cryptoService = cryptoService;
    }

    @Transactional(readOnly = true)
    public AwsConnectionResponse getStatus() {
        return repository.findTopByOrderByUpdatedAtDesc()
            .map(AwsConnectionResponse::from)
            .orElseGet(AwsConnectionResponse::disconnected);
    }

    @Transactional
    public AwsConnectionResponse connect(ConnectAwsRequest request) {
        String region = request.region().trim();
        String accessKeyId = request.accessKeyId().trim();
        String secretAccessKey = request.secretAccessKey().trim();

        AwsIdentityClient.AwsCallerIdentity identity =
            identityClient.verifyCredentials(region, accessKeyId, secretAccessKey);

        String encryptedSecret = cryptoService.encrypt(secretAccessKey);

        AwsConnection connection = repository.findTopByOrderByUpdatedAtDesc()
            .map(existing -> {
                existing.updateCredentials(
                    region,
                    accessKeyId,
                    encryptedSecret,
                    identity.accountId(),
                    identity.arn()
                );
                return existing;
            })
            .orElseGet(() -> new AwsConnection(
                region,
                accessKeyId,
                encryptedSecret,
                identity.accountId(),
                identity.arn()
            ));

        return AwsConnectionResponse.from(repository.save(connection));
    }

    @Transactional
    public AwsConnectionResponse disconnect() {
        repository.deleteAll();
        return AwsConnectionResponse.disconnected();
    }
}
