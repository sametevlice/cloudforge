package com.cloudforge.platform.aws;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface AwsConnectionRepository extends JpaRepository<AwsConnection, UUID> {
    Optional<AwsConnection> findTopByOrderByUpdatedAtDesc();
}
