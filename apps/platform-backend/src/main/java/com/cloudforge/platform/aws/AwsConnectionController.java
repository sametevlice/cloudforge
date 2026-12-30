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

    public AwsConnectionController(AwsConnectionService service) {
        this.service = service;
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
}
