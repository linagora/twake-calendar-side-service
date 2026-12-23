# opensearch.properties

Optional. If omitted the side service will default to memory data structure.

This file in mostly based on Apache James [opensearch.properties]() file.

The following properties are supported:

 - `opensearch.hosts`
 - `opensearch.user`
 - `opensearch.password`
 - `opensearch.hostScheme`
 - `opensearch.hostScheme.https.sslValidationStrategy`
 - `opensearch.hostScheme.https.hostNameVerifier`
 - `opensearch.nb.shards`
 - `opensearch.nb.replica`
 - `opensearch.retryConnection.maxRetries`
 - `opensearch.retryConnection.minDelay`

## TMail-backed autocomplete

In addition, the auto-complete properties defined in [Twake mail documentation](https://github.com/linagora/tmail-backend/blob/master/docs/modules/ROOT/pages/tmail-backend/configure/opensearch.adoc)
needs to be specified. This includes:

 - `opensearch.index.contact.user.name`
 - `opensearch.alias.read.contact.user.name`
 - `opensearch.alias.write.contact.user.name`
 - `opensearch.index.contact.domain.name`
 - `opensearch.alias.read.contact.domain.name`
 - `opensearch.alias.write.contact.domain.name`
 - `opensearch.index.contact.min.ngram`
 - `opensearch.index.contact.max.ngram.diff`

## Collection-aware contact autocomplete

The WebAdmin contact autocomplete reindex task uses the same autocomplete backend selection as the existing TMail
search engine: an in-memory collection index for memory autocomplete, or a separate persistent collection-aware index
for OpenSearch autocomplete. The TMail search engine remains bound independently. In OpenSearch mode, application
initialization creates the collection index and its read/write aliases with the settings below.

Optional settings for the separate collection-aware contact index:

| Property | Default |
| --- | --- |
| `opensearch.index.contact.autocomplete.name` | `contact-autocomplete` |
| `opensearch.alias.read.contact.autocomplete.name` | `contact-autocomplete-read` |
| `opensearch.alias.write.contact.autocomplete.name` | `contact-autocomplete-write` |
| `opensearch.contact.autocomplete.max.routing.keys` | `32` |

`max.routing.keys` must be >= 0. Above this collection count, autocomplete searches all shards; `0` disables search
routing. Collection filters still apply.

Uses the shared shard, replica and TMail n-gram settings listed above.

JVM option `-Dopensearch.contact.autocomplete.name.ignore.above=8191` limits name keyword length (positive integer).
Longer names stay in `_source` but skip keyword indexing. Higher values risk Lucene's term limit.
Existing indexes need a mapping update or rebuild.
