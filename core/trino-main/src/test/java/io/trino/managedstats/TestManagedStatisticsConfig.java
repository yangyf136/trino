/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.trino.managedstats;

import com.google.common.collect.ImmutableMap;
import io.airlift.configuration.testing.ConfigAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

public class TestManagedStatisticsConfig
{
    @Test
    void testDefaults()
    {
        ConfigAssertions.assertRecordedDefaults(ConfigAssertions.recordDefaults(ManagedStatisticsConfig.class)
                .setEnabled(false)
                .setClusterId(null)
                .setScopeFile(null));
    }

    @Test
    void testExplicitPropertyMappings(@TempDir Path directory)
    {
        Path file = directory.resolve("scope.json");
        ConfigAssertions.assertFullMapping(ImmutableMap.of(
                        "managed-statistics.enabled", "true",
                        "managed-statistics.cluster-id", "test",
                        "managed-statistics.scope-file", file.toString()),
                new ManagedStatisticsConfig()
                        .setEnabled(true)
                        .setClusterId("test")
                        .setScopeFile(file.toFile()));
    }
}
