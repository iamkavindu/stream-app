package dev.iamkavindu.streamapp.backend.video;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConditionalOnProperty(name = "streamapp.processing.stall.enabled", havingValue = "true", matchIfMissing = true)
public class StalledProcessingJob {

    private static final Logger log = LoggerFactory.getLogger(StalledProcessingJob.class);

    private final VideoService videoService;
    private final Duration timeout;

    // The default must exceed five receives at the Lambda queue's 1,800-second visibility (2.5 hours).
    public StalledProcessingJob(
            VideoService videoService,
            @Value("${streamapp.processing.stall.timeout:3h}") Duration timeout) {
        this.videoService = videoService;
        this.timeout = timeout;
    }

    @Scheduled(fixedDelayString = "${streamapp.processing.stall.interval:5m}")
    public void failStalledProcessing() {
        var updated = videoService.markStalledProcessingFailed(timeout);
        if (updated > 0) {
            log.warn("Marked {} stalled processing row(s) as FAILED (timeout={})", updated, timeout);
        }
    }
}
