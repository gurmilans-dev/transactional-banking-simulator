package io.github.gurmilansdev.bankingsim.platform.metrics.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Path;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.system.DiskSpaceMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class MetricsConfigurationTest {

    private final Path workingDirectory = Path.of("").toAbsolutePath();

    @Test
    void theDiskGaugesNameTheConfiguredDirectoryInsteadOfTheMachinesFolders() {
        MeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(new MetricsConfiguration().diskSpacePathRelativeToWorkingDirectory());

        // The binder Spring Boot uses, with its default directory: it labels the gauges with the absolute path.
        new DiskSpaceMetrics(new File(".")).bindTo(registry);

        assertThat(registry.get("disk.free").gauge().getId().getTag("path")).isEqualTo(".");
        assertThat(registry.get("disk.total").gauge().getId().getTag("path")).isEqualTo(".");
        assertThat(registry.get("disk.total").gauge().value()).as("the measure itself is kept").isPositive();
    }

    @Test
    void aDirectoryInsideTheWorkingDirectoryIsShownRelativeToIt() {
        assertThat(MetricsConfiguration.relativeTo(workingDirectory, workingDirectory.toString())).isEqualTo(".");
        assertThat(MetricsConfiguration.relativeTo(workingDirectory, workingDirectory.resolve("data").toString()))
                .isEqualTo("data");
    }

    @Test
    void aDirectoryOutsideTheWorkingDirectoryKeepsTheConfiguredPath() {
        String elsewhere = workingDirectory.getRoot().resolve("bankingsim-data").toString();

        assertThat(MetricsConfiguration.relativeTo(workingDirectory, elsewhere)).isEqualTo(elsewhere);
    }

    @Test
    void otherMetersWithAPathLabelAreLeftAlone() {
        MeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(MetricsConfiguration.diskSpacePathRelativeTo(workingDirectory));
        String absolute = workingDirectory.resolve("data").toString();

        registry.counter("other.meter", "path", absolute);

        assertThat(registry.get("other.meter").counter().getId().getTag("path")).isEqualTo(absolute);
    }
}
