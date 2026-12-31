package dev.iamkavindu.streamapp.lambda.transcode;

import dev.iamkavindu.streamapp.lambda.aws.S3ObjectKeys;
import dev.iamkavindu.streamapp.lambda.support.FfmpegConditions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@EnabledIf("dev.iamkavindu.streamapp.lambda.support.FfmpegConditions#isAvailable")
class HlsTranscodeCommandIntegrationTest {

    @Value("${app.ffmpeg.path}")
    String ffmpegPath;

    @TempDir
    Path workDir;

    @Test
    void ffmpegProducesHlsArtifacts() throws Exception {
        var input = workDir.resolve("input.mp4");
        generateTenBitMp4(input);
        var outputDir = workDir.resolve("out");
        Files.createDirectories(outputDir);

        var command = HlsTranscodeCommand.build(ffmpegPath, input, outputDir);
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertThat(process.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();

        assertThat(Files.exists(HlsTranscodeCommand.playlistPath(outputDir))).isTrue();
        assertThat(Files.exists(HlsTranscodeCommand.mediaPath(outputDir))).isTrue();
        assertThat(Files.readString(HlsTranscodeCommand.playlistPath(outputDir))).contains("#EXTM3U");
        assertThat(describe(HlsTranscodeCommand.mediaPath(outputDir)))
                .as("10-bit input must become 8-bit 4:2:0, the most widely supported H.264 format")
                .containsPattern("Video: h264.* yuv420p\\b");
    }

    private String describe(Path media) throws Exception {
        // With no output file ffmpeg prints the stream details and exits nonzero.
        var process = new ProcessBuilder(ffmpegPath, "-hide_banner", "-i", media.toString())
                .redirectErrorStream(true).start();
        return new String(process.getInputStream().readAllBytes());
    }

    private void generateTenBitMp4(Path output) throws Exception {
        var command = List.of(
                ffmpegPath,
                "-y",
                "-f",
                "lavfi",
                "-i",
                "testsrc=duration=1:size=320x240:rate=1",
                "-c:v",
                "libx264",
                "-preset",
                "ultrafast",
                "-pix_fmt",
                "yuv420p10le",
                "-t",
                "1",
                output.toString());
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertThat(process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
    }
}
