package com.safar.services.scheduler;

import com.safar.services.service.VendorRewardService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every hour: write down new first-booking rewards, then release the ones whose waiting days are over. */
@Component
@RequiredArgsConstructor
public class VendorRewardJob {

    private final VendorRewardService rewards;

    @Scheduled(fixedDelayString = "${services.vendor-reward.check-ms:3600000}", initialDelay = 330000)
    public void run() {
        rewards.collect();
        rewards.release();
    }
}
