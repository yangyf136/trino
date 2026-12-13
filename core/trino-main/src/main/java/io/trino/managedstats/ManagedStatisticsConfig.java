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

import io.airlift.configuration.Config;
import io.airlift.configuration.ConfigDescription;

import java.io.File;

public class ManagedStatisticsConfig
{
    private boolean enabled;
    private String clusterId;
    private File scopeFile;

    public boolean isEnabled()
    {
        return enabled;
    }

    @Config("managed-statistics.enabled")
    @ConfigDescription("Enable managed statistics on the coordinator")
    public ManagedStatisticsConfig setEnabled(boolean enabled)
    {
        this.enabled = enabled;
        return this;
    }

    public String getClusterId()
    {
        return clusterId;
    }

    @Config("managed-statistics.cluster-id")
    @ConfigDescription("Trusted cluster identifier for the statistics scope mapping")
    public ManagedStatisticsConfig setClusterId(String clusterId)
    {
        this.clusterId = clusterId;
        return this;
    }

    public File getScopeFile()
    {
        return scopeFile;
    }

    @Config("managed-statistics.scope-file")
    @ConfigDescription("Local administrator-issued statistics scope mapping")
    public ManagedStatisticsConfig setScopeFile(File scopeFile)
    {
        this.scopeFile = scopeFile;
        return this;
    }
}
