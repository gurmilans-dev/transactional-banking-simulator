package io.github.gurmilansdev.bankingsim.platform.metrics.internal;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Keeps the machine's folders out of the metrics (architecture §12.2).
 *
 * <p>Spring Boot's disk-space gauges ({@code disk.free}, {@code disk.total}) label the measured directory
 * with its absolute path. On a developer machine that path holds the operating-system user name and the
 * folders around the project, and it differs from one machine to the next. The gauges stay, because a
 * full disk is worth seeing; their {@code path} label becomes the directory relative to the working
 * directory, as configured: {@code "."} by default. A directory outside the working directory keeps its
 * path, because someone chose it explicitly in {@code management.metrics.system.diskspace.paths}.
 */
@Configuration(proxyBeanMethods = false)
class MetricsConfiguration {

    private static final String DISK_METER_PREFIX = "disk.";

    private static final String PATH_TAG = "path";

    @Bean
    MeterFilter diskSpacePathRelativeToWorkingDirectory() {
        return diskSpacePathRelativeTo(Path.of("").toAbsolutePath());
    }

    static MeterFilter diskSpacePathRelativeTo(Path workingDirectory) {
        return new MeterFilter() {
            @Override
            public Meter.Id map(Meter.Id id) {
                String path = id.getTag(PATH_TAG);
                if (path == null || !id.getName().startsWith(DISK_METER_PREFIX)) {
                    return id;
                }
                return id.withTag(Tag.of(PATH_TAG, relativeTo(workingDirectory, path)));
            }
        };
    }

    static String relativeTo(Path workingDirectory, String path) {
        Path absolute;
        try {
            absolute = Path.of(path);
        }
        catch (InvalidPathException ex) {
            return path;
        }
        if (!absolute.isAbsolute() || !absolute.startsWith(workingDirectory)) {
            return path;
        }
        String relative = workingDirectory.relativize(absolute).toString();
        return relative.isEmpty() ? "." : relative;
    }
}
