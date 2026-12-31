package dev.iamkavindu.streamapp.backend.video;



import tools.jackson.databind.ObjectMapper;

import dev.iamkavindu.streamapp.backend.aws.AwsMessagingResources;

import dev.iamkavindu.streamapp.backend.aws.S3ObjectKeys;

import dev.iamkavindu.streamapp.backend.aws.S3Service;

import dev.iamkavindu.streamapp.backend.aws.S3UploadEventParser;

import dev.iamkavindu.streamapp.backend.exception.DuplicateVideoUploadException;

import dev.iamkavindu.streamapp.backend.exception.VideoNotFoundException;

import dev.iamkavindu.streamapp.backend.exception.VideoNotReadyException;

import dev.iamkavindu.streamapp.backend.exception.UploadNotRetryableException;

import dev.iamkavindu.streamapp.backend.video.model.SignedGetUrlRecord;

import dev.iamkavindu.streamapp.backend.video.model.SignedUrlCreatedRecord;

import dev.iamkavindu.streamapp.backend.video.model.VideoRecord;

import dev.iamkavindu.streamapp.backend.video.model.VideoStatus;

import dev.iamkavindu.streamapp.backend.video.model.VideoStatusUpdateRecord;

import dev.iamkavindu.streamapp.backend.video.model.UploadRetryRecord;
import dev.iamkavindu.streamapp.backend.video.model.ProcessingAttemptRecord;
import dev.iamkavindu.streamapp.backend.video.model.ProcessingJobRecord;

import io.awspring.cloud.sqs.annotation.SqsListener;

import org.slf4j.Logger;

import org.slf4j.LoggerFactory;

import org.springframework.dao.DuplicateKeyException;

import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Propagation;

import org.springframework.transaction.annotation.Transactional;



import java.time.Duration;

import java.util.HexFormat;

import java.util.List;

import java.util.UUID;



import static io.awspring.cloud.sqs.annotation.SqsListenerAcknowledgementMode.ON_SUCCESS;



@Service

public class VideoService {



    private static final Logger log = LoggerFactory.getLogger(VideoService.class);



    private final VideoRepository videoRepository;

    private final S3Service s3Service;

    private final S3UploadEventParser uploadEventParser;

    private final ObjectMapper objectMapper;



    public VideoService(

            VideoRepository videoRepository,

            S3Service s3Service,

            S3UploadEventParser uploadEventParser,

            ObjectMapper objectMapper) {

        this.videoRepository = videoRepository;

        this.s3Service = s3Service;

        this.uploadEventParser = uploadEventParser;

        this.objectMapper = objectMapper;

    }



    @Transactional(

            propagation = Propagation.REQUIRES_NEW,

            rollbackFor = DuplicateVideoUploadException.class)

    public SignedUrlCreatedRecord createSignedUploadUrl(String fileName, String sha256Hex) {

        var shaHex = HexFormat.of().parseHex(sha256Hex);

        var unfinished = videoRepository.findUnfinishedUploadForUpdate(shaHex);
        if (unfinished.isPresent()) {
            var resumed = retryUpload(unfinished.get());
            return new SignedUrlCreatedRecord(resumed.uploadId(), resumed.signedUrl(), resumed.fileName());
        }

        var uploadId = UUID.randomUUID();



        try {

            videoRepository.createPendingUploadEntry(uploadId, fileName, shaHex);

        } catch (DuplicateKeyException e) {

            throw new DuplicateVideoUploadException(fileName);

        }



        var signedUrl = s3Service.createSignedPutUrl(uploadId, fileName, shaHex);

        return new SignedUrlCreatedRecord(uploadId, signedUrl, fileName);

    }



    @Transactional
    public UploadRetryRecord retryUpload(UUID uploadId) {
        var video = videoRepository.findByUploadIdForUpdate(uploadId)
                .orElseThrow(() -> new VideoNotFoundException(uploadId));
        if (video.status() == VideoStatus.FAILED && !videoRepository.reopenExpiredUpload(uploadId)) {
            throw new UploadNotRetryableException(uploadId, video.status());
        }
        if (video.status() == VideoStatus.PLAY_READY || video.status() == VideoStatus.TRANSCODING_IN_PROGRESS) {
            return new UploadRetryRecord(uploadId, video.fileName(), true, null);
        }
        if (s3Service.uploadSourceExists(uploadId, video.fileName())) {
            var job = new ProcessingJobRecord(1, "TRANSCODE", uploadId, uploadId,
                    S3ObjectKeys.uploadObjectKey(uploadId, video.fileName()));
            videoRepository.startReceivedUpload(uploadId, objectMapper.writeValueAsString(job));
            return new UploadRetryRecord(uploadId, video.fileName(), true, null);
        }
        videoRepository.refreshAwaitingUpload(uploadId);
        var signedUrl = s3Service.createSignedPutUrl(uploadId, video.fileName(),
                videoRepository.findSha256(uploadId));
        return new UploadRetryRecord(uploadId, video.fileName(), false, signedUrl);
    }

    public List<VideoRecord> listVideos() {

        return videoRepository.findAll();

    }

    @Transactional(readOnly = true)
    public List<ProcessingAttemptRecord> listAttempts(UUID uploadId) {
        videoRepository.findByUploadId(uploadId).orElseThrow(() -> new VideoNotFoundException(uploadId));
        return videoRepository.findAttempts(uploadId);
    }

    @Transactional

    public int markStaleAwaitingUploadsFailed(Duration ttl) {

        return videoRepository.markStaleAwaitingUploadsFailed(ttl);

    }

    @Transactional
    public int markStalledProcessingFailed(Duration timeout) {
        return videoRepository.markStalledProcessingFailed(timeout);
    }



    public SignedGetUrlRecord createSignedGetUrl(UUID uploadId) {

        var video = videoRepository.findByUploadId(uploadId)

                .orElseThrow(() -> new VideoNotFoundException(uploadId));



        if (video.status() != VideoStatus.PLAY_READY) {

            throw new VideoNotReadyException(uploadId, video.status());

        }



        var artifact = videoRepository.findPlaybackArtifact(uploadId);
        if (artifact.isPresent()) {
            var current = artifact.get();
            return new SignedGetUrlRecord(uploadId, current.playlistKey(),
                    s3Service.createSignedPlaylistGetUrl(uploadId, current.attemptId(), current.playlistKey()));
        }

        var objectKey = S3ObjectKeys.streamPlaylistKey(uploadId);

        var signedUrl = s3Service.createSignedPlaylistGetUrl(uploadId);

        return new SignedGetUrlRecord(uploadId, objectKey, signedUrl);

    }



    @SqsListener(

            acknowledgementMode = ON_SUCCESS,

            queueNames = AwsMessagingResources.UPLOAD_BACKEND_QUEUE)

    @Transactional

    public void onUploadComplete(String message) {

        var event = uploadEventParser.parseSqsMessage(message);

        if (event.isEmpty()) {

            log.warn("Ignoring unparseable upload-complete message");

            return;

        }



        var uploadId = event.get().uploadId();

        // A slow transfer can finish after its session expired; the stored file makes it valid again.
        videoRepository.findByUploadIdForUpdate(uploadId);
        videoRepository.reopenExpiredUpload(uploadId);

        var updated = videoRepository.updateStatus(

                uploadId, VideoStatus.AWAITING_UPLOAD, VideoStatus.TRANSCODING_IN_PROGRESS);



        if (updated) {

            log.info("Upload complete for {} — status set to TRANSCODING_IN_PROGRESS", uploadId);

        } else {

            log.warn(

                    "Upload complete for {} — no row updated (expected AWAITING_UPLOAD)",

                    uploadId);

        }

    }



    @SqsListener(

            acknowledgementMode = ON_SUCCESS,

            queueNames = AwsMessagingResources.TRANSCODE_COMPLETE_QUEUE)

    @Transactional

    public void onTranscodeComplete(String message) {

        VideoStatusUpdateRecord update;

        try {

            update = objectMapper.readValue(message, VideoStatusUpdateRecord.class);

        } catch (Exception e) {

            log.warn("Ignoring unparseable transcode-complete message: {}", e.getMessage());

            return;

        }



        if (update == null || update.uploadId() == null || update.status() == null) {
            log.warn("Ignoring transcode-complete message with missing uploadId or status");
            return;
        }

        if (update.status() != VideoStatus.PLAY_READY && update.status() != VideoStatus.FAILED) {
            log.warn("Ignoring transcode-complete message for {} with unexpected status {}",
                    update.uploadId(), update.status());
            return;
        }

        if ((!update.isLegacy() && !update.isAttemptResult()) || !update.hasValidFailureMetadata()) {
            log.warn("Ignoring transcode-complete message for {} with invalid attempt/version contract",
                    update.uploadId());
            return;
        }

        if (update.isAttemptResult() && update.status() == VideoStatus.PLAY_READY
                && !update.uploadId().equals(update.attemptId()) && update.playlistKey() == null) {
            log.warn("Ignoring retry success without an attempt-scoped artifact for {} / {}",
                    update.uploadId(), update.attemptId());
            return;
        }

        if (update.playlistKey() != null && (!update.isAttemptResult() || update.status() != VideoStatus.PLAY_READY
                || !S3ObjectKeys.isExecutionPlaylistKey(update.uploadId(), update.attemptId(), update.playlistKey()))) {
            log.warn("Ignoring invalid playback artifact for upload {}", update.uploadId());
            return;
        }

        var updated = update.isLegacy()
                ? videoRepository.completeTranscode(update.uploadId(), update.status())
                : videoRepository.completeTranscode(update.uploadId(), update.attemptId(), update.status(),
                        update.failureCode(), update.failureDetail(), update.playlistKey());
        if (updated) {
            log.info("Transcode complete for {} — status set to {}", update.uploadId(), update.status());
            return;
        }

        var current = videoRepository.findByUploadId(update.uploadId());
        if (update.isAttemptResult()) {
            log.debug("Attempt result for {} / {} did not settle an active matching row",
                    update.uploadId(), update.attemptId());
            return;
        }
        if (current.isEmpty()) {
            log.warn("Ignoring transcode-complete message for unknown upload {}", update.uploadId());
        } else if (current.get().status() == update.status()) {
            log.debug("Ignoring duplicate transcode-complete message for {} with status {}",
                    update.uploadId(), update.status());
        } else {
            log.warn("Ignoring conflicting transcode-complete message for {}: existing {}, received {}",
                    update.uploadId(), current.get().status(), update.status());
        }
    }
}
