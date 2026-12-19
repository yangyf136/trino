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

-- Deploy once with the schema owner's credentials, outside the query path.
BEGIN;
CREATE SCHEMA managed_stats;

-- Reserve before collection. A failed collection may leave a gap, but must never reuse its number.
CREATE SEQUENCE managed_stats.collection_generation AS bigint NO CYCLE;

-- Keep the complete scope key and exactly one committed row per scope.
CREATE TABLE managed_stats.current_table_stats (
    scope_key bytea PRIMARY KEY CHECK (octet_length(scope_key) > 0),
    generation bigint NOT NULL CHECK (generation > 0),
    batch_id text NOT NULL CHECK (btrim(batch_id) <> ''),
    collected_at timestamptz NOT NULL CHECK (isfinite(collected_at)),
    published_at timestamptz NOT NULL DEFAULT clock_timestamp() CHECK (isfinite(published_at)),
    row_count bigint NOT NULL CHECK (row_count >= 0)
);
COMMIT;
