package com.foobar.wallet.web;

import com.foobar.wallet.service.WalletWorkloadService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/demo")
public class WalletDemoController {

    private final WalletWorkloadService workloadService;

    public WalletDemoController(WalletWorkloadService workloadService) {
        this.workloadService = workloadService;
    }

    @PostMapping("/workload")
    public Map<String, Object> triggerWorkload(@RequestParam(defaultValue = "5") int count) {
        return workloadService.runWorkload(count);
    }
}
