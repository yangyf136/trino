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

-- Deploy once as schema owner after draining every 001 writer. Never run on a query path.
BEGIN;

-- One durable row per physical object, including after DROP. Source versions can change,
-- but registering the same physical name must never reset its epoch.
CREATE TABLE managed_stats.object_state (
    object_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    cluster_id text NOT NULL CHECK (cluster_id <> ''),
    source_version text NOT NULL CHECK (source_version <> ''),
    instance_id uuid NOT NULL,
    remote_catalog text,
    remote_schema text,
    remote_table text NOT NULL CHECK (remote_table <> ''),
    data_epoch text NOT NULL CHECK (data_epoch <> ''),
    aliases jsonb NOT NULL CHECK (jsonb_typeof(aliases) = 'array' AND jsonb_array_length(aliases) > 0),
    object_epoch bigint NOT NULL DEFAULT 1 CHECK (object_epoch > 0),
    state text NOT NULL CHECK (state IN ('ACTIVE', 'INVALIDATING', 'INVALID', 'QUARANTINED')),
    operation_id uuid,
    CHECK ((state IN ('INVALIDATING', 'QUARANTINED')) = (operation_id IS NOT NULL)),
    UNIQUE NULLS NOT DISTINCT (cluster_id, instance_id, remote_catalog, remote_schema, remote_table)
);

-- Array entries hold the exact logical catalog, catalogId, schema and table, never users.
CREATE INDEX object_aliases ON managed_stats.object_state USING gin (aliases jsonb_path_ops);
CREATE INDEX pending_changes ON managed_stats.object_state (operation_id) WHERE operation_id IS NOT NULL;

ALTER TABLE managed_stats.current_table_stats
    ADD COLUMN object_id uuid REFERENCES managed_stats.object_state (object_id),
    ADD COLUMN object_epoch bigint,
    -- Existing rows remain unbound. New writes, even from a stale 001 client, must supply both.
    ADD CONSTRAINT registered_version CHECK (object_id IS NOT NULL AND object_epoch IS NOT NULL AND object_epoch > 0) NOT VALID;
CREATE INDEX statistics_by_object ON managed_stats.current_table_stats (object_id, object_epoch);

COMMIT;
