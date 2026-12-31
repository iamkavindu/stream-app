package dev.iamkavindu.streamapp.backend.video.model;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/** signedUrl is absent when an unfinished upload was resumed and its source had already arrived. */
public record SignedUrlCreatedRecord(
        @NonNull UUID uploadId,
        @Nullable String signedUrl,
        @NonNull String fileName
) {
}
