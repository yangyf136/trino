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
package io.trino.spi.connector;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * Coordinator-only evidence from a connector that verified the original table and its
 * fixed service identity on the same connection. Only the protected scan handle may be
 * used for collection. It must retain the source constraint through pushdown and retries.
 */
public record ManagedStatisticsBinding(ManagedStatisticsTarget target, Source source, ConnectorTableHandle scanHandle)
{
    public ManagedStatisticsBinding
    {
        requireNonNull(target, "target is null");
        requireNonNull(source, "source is null");
        requireNonNull(scanHandle, "scanHandle is null");
    }

    /**
     * The version is supplied by trusted catalog configuration. Credentials never belong here.
     */
    public record Source(String version, UUID instanceId, String account, String roles)
    {
        public Source
        {
            requireNonNull(instanceId, "instanceId is null");
            if (version.isBlank() || account.isBlank() || roles.isBlank() || instanceId.equals(new UUID(0, 0))) {
                throw new IllegalArgumentException("Incomplete managed statistics source");
            }
        }

        @Override
        public String toString()
        {
            return "Source[redacted]";
        }
    }
}
