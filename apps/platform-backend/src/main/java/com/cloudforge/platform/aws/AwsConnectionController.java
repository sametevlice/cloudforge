package com.cloudforge.platform.aws;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/aws")
public class AwsConnectionController {

    private final AwsConnectionService service;
    private final AwsProvisioningService provisioningService;

    public AwsConnectionController(
        AwsConnectionService service,
        AwsProvisioningService provisioningService
    ) {
        this.service = service;
        this.provisioningService = provisioningService;
    }

    @GetMapping("/status")
    public AwsConnectionResponse status() {
        return service.getStatus();
    }

    @PostMapping("/connect")
    public AwsConnectionResponse connect(@Valid @RequestBody ConnectAwsRequest request) {
        return service.connect(request);
    }

    @DeleteMapping("/disconnect")
    public AwsConnectionResponse disconnect() {
        return service.disconnect();
    }

    @PostMapping("/provision")
    public AwsConnectionResponse provision() {
        return provisioningService.provision();
    }

    @DeleteMapping("/runtime")
    public AwsConnectionResponse destroyRuntime() {
        return provisioningService.destroyRuntime();
    }
}
