# weatherhub-proxy

[![Maven and Docker build](https://github.com/IAmKonni/weatherhub-proxy/actions/workflows/maven_and_docker.yml/badge.svg)](https://github.com/IAmKonni/weatherhub-proxy/actions/workflows/maven_and_docker.yml)

weatherhub-proxy is a Quarkus-based implementation for reading Weatherhub / Mobile Alerts sensors and exposing them via a REST interface in JSON format.

### Data sources

* The **list of sensors and their names** come from the web portal https://measurements.mobile-alerts.eu
  (the official API cannot list the sensors of a phone id). The portal is asked at most once per hour for it.
* The **current values** come from the [official Mobile Alerts REST API](https://mobile-alerts.eu/info/public_server_api_documentation.pdf)
  first. It additionally reports a low battery and when a sensor was last seen.
* For sensors the REST API delivers no values for (unsupported types, no measurement) and whenever the
  REST API is unavailable, the values of the portal are used.
* Rain sensors: `rainfall` is the value of the portal (rain of a recent period, as before); API v2 additionally
  returns `rainTotal`, the accumulated rain since the last reset from the REST API.
* The **history** always comes from the portal.

Supported sensors:

* simple temperature/humidity sensors
* temperature/humidity "sensors" with multiple sensors
* rainfall sensors

## Installation / Setup

The REST endpoint is exposed on port 8080. There is nothing else to configure.

The image is a native executable (no JVM) for `linux/amd64` and `linux/arm64` (e.g. Raspberry Pi 4/5) and is
published to Docker Hub and the GitHub Container Registry:

* `iamkonni/weatherhub-proxy`
* `ghcr.io/iamkonni/weatherhub-proxy`

| Tag | Description |
|---|---|
| `latest` | Latest build of `master` |
| `2.1.0`, `2.1`, `2` | Releases; pin `2` to get all compatible updates |
| `<commit sha>` | Build of a specific commit of `master` |

Optional environment variables:

| Variable | Default | Description |
|---|---|---|
| `WEATHERHUB_BASE_URL` | `https://measurements.mobile-alerts.eu/` | URL of the Mobile Alerts web portal |
| `WEATHERHUB_TIMEOUT` | `PT15S` | Timeout for requests to the portal (ISO-8601 duration) |
| `WEATHERHUB_API_ENABLED` | `true` | Use the official REST API for current values; `false` uses the portal only |
| `WEATHERHUB_API_URL` | `https://www.data199.com/api/pv1/device/lastmeasurement` | URL of the official REST API |
| `WEATHERHUB_DIRECTORY_TTL` | `PT1H` | How often the list of sensors and their names is read from the portal |
| `WEATHERHUB_ZONE` | `Europe/Berlin` | Time zone of the portal; API v2 timestamps carry its offset |
| `WEATHERHUB_CACHE_TTL` | `PT60S` | How long results are served from the cache without asking the portal again; `PT0S` disables caching |
| `WEATHERHUB_CACHE_STALE_MAX_AGE` | `PT1H` | Maximum age of the last good result that is served while the portal is unavailable |
| `QUARKUS_LOG_CATEGORY__ROCKS_KONRATH__LEVEL` | `INFO` | Set to `DEBUG` to log requests and parser details |

Health and metrics endpoints: `/q/health`, `/q/health/live`, `/q/health/ready`, `/q/metrics`.

### Health check

The image contains a Docker `HEALTHCHECK` (every 30 seconds, unhealthy after 3 failed checks), so
`docker ps`, Portainer, Arcane and similar tools show the container as `healthy` or `unhealthy` without any
configuration. Since the image has no shell and no curl/wget, the application binary checks itself:
`/application --healthcheck` asks `/q/health` of the running instance and exits with `0` (HTTP 200) or `1`.
The answer is shown in the health log (`docker inspect --format '{{json .State.Health}}' weatherhub-proxy`).

| Variable | Default | Description |
|---|---|---|
| `QUARKUS_HTTP_PORT` | `8080` | Port the application listens on; the health check follows it |
| `WEATHERHUB_HEALTHCHECK_PATH` | `/q/health` | Endpoint asked by the health check, e.g. `/q/health/live` |

Interval and timeouts can be changed in docker-compose; `test` must stay in exec form:

```yaml
    healthcheck:
      test: ["CMD", "/application", "--healthcheck"]
      interval: 60s
      timeout: 5s
      start_period: 15s
      retries: 3
```

### Caching and resilience

The sensors only transmit every few minutes, so results are cached per phone id (and per sensor for the
history). Failed requests to the portal (network errors, timeouts, HTTP 5xx) are retried once. If most of
the recent requests fail, a circuit breaker pauses requests to the portal for one minute. While the portal
is unavailable, the last good result is served (up to `WEATHERHUB_CACHE_STALE_MAX_AGE`).

### Metrics

Besides the standard Quarkus metrics, `/q/metrics` (Prometheus format) contains:

| Metric | Description |
|---|---|
| `weatherhub_upstream_requests_seconds{page,outcome}` | Duration and count of requests to the portal (`outcome`: `success`, `http_4xx`, `http_5xx`, `io_error`, …) |
| `weatherhub_upstream_last_success_seconds` | Time of the last successful portal request (epoch seconds) |
| `weatherhub_cache_requests_total{cache,result}` | Cache usage (`result`: `hit`, `miss`, `stale`, `error`) |
| `weatherhub_sensor_values_total{source}` | Sensor values by source (`api` = official REST API, `portal`) |
| `weatherhub_parser_skipped_tiles_total` | Sensor tiles that could not be parsed; a rising value usually means the portal changed its HTML |

This is an example docker-compose file that can be used.

```docker-compose.yml
services:
  weatherhub-proxy:
    image: iamkonni/weatherhub-proxy:latest
    container_name: weatherhub-proxy
    environment:
      - TZ=Europe/Berlin
    restart: unless-stopped
    ports:
      - "8080:8080"
```

You can use this shell/cli command as well

```shell
docker run -d --name weatherhub-proxy --restart unless-stopped -p 8080:8080 iamkonni/weatherhub-proxy:latest
```

## API v2

API v2 is described as OpenAPI at `/q/openapi`, with an interactive Swagger UI at `/q/swagger-ui`.
The versioned contract is in [`openapi/openapi.yaml`](openapi/openapi.yaml).

| Request | Description |
|---|---|
| `GET /api/v2/phones/{phoneId}/sensors` | All sensors with their latest measurement |
| `GET /api/v2/phones/{phoneId}/sensors/{sensorId}` | One sensor |
| `GET /api/v2/phones/{phoneId}/sensors/{sensorId}/history?from=2022-09-19&to=2022-09-23` | History of the days `from` to `to` (inclusive, at most 31 days; default: the last 5 days) |

Differences to v1:

* `type` (`thermal`, `thermal-multi`, `rain`) instead of the Java class name in `sensorClass`
* timestamps with offset, e.g. `2022-09-23T09:24:26+02:00`
* `lowBattery` and `lastSeen` (last transmission, also without new measurement) for values from the REST API;
  `null` for values from the portal
* rain sensors: `rainTotal` (accumulated rain since the last reset) in addition to `rainfall`
* multi sensors: indoor values in `temperature`/`humidity`, external channels in `channels`
* history: stable keys (`measurement`: `temperature`, `humidity`, `rain`; `channel` for multi sensors) and units like `°C`
* errors as [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) problem details (`application/problem+json`):
  `400` invalid id or period, `404` unknown sensor, `502` portal error, `503` requests to the portal paused
  (with `Retry-After`), `504` portal timeout
* header `Age`: seconds since the data was fetched from the portal; `X-Weatherhub-Stale: true` while older
  data is served because the portal is unavailable

```application/json
[
  {
    "id": "0305E29CC32E",
    "type": "thermal",
    "label": "Außen",
    "time": "2022-09-23T09:24:26+02:00",
    "lowBattery": false,
    "lastSeen": "2022-09-23T09:24:29+02:00",
    "temperature": 6.5,
    "humidity": 87
  },
  {
    "id": "115CCE323FAD",
    "type": "thermal-multi",
    "label": "Wohnen",
    "time": "2022-09-23T09:23:45+02:00",
    "lowBattery": null,
    "lastSeen": null,
    "temperature": 22.8,
    "humidity": 60,
    "channels": [
      { "channel": 1, "temperature": 23.1, "humidity": 46 },
      { "channel": 2, "temperature": 22.7, "humidity": 59 },
      { "channel": 3, "temperature": 21.7, "humidity": 49 }
    ]
  }
]
```

## API v1 (deprecated)

API v1 stays available unchanged for existing integrations. Use API v2 for new ones.

### Querying the sensor data

Just use HTTP GET requests to the following endpoint:

```endpoint
http(s)://host:8080/sensor/all/<phoneid>
```

The `<phoneid>` can be read out in the WeatherHub / Mobile-Alerts app on your smartphone.
  
The response should look like:
  
```application/json
[
  {
    "id": "0305E29CC32E",
    "label": "Außen",
    "time": "2022-09-23T09:24:26",
    "temperature": 6.5,
    "humidity": 87,
    "sensorClass": "rocks.konrath.weatherhub.ThermalSensor"
  },
  {
    "id": "0320B7FB6650",
    "label": "Garage",
    "time": "2022-09-23T09:25:53",
    "temperature": 13.1,
    "humidity": 64,
    "sensorClass": "rocks.konrath.weatherhub.ThermalSensor"
  },
  {
    "id": "085148DB8CA0",
    "label": "Regensensor",
    "time": "2022-09-22T14:13:16",
    "rainfall": 0.5,
    "sensorClass": "rocks.konrath.weatherhub.RainSensor"
  },
  {
    "id": "1236FB3D35A1",
    "label": "Schlafzimmer",
    "time": "2022-09-23T09:19:08",
    "temperature": 21.4,
    "humidity": 54,
    "sensorClass": "rocks.konrath.weatherhub.ThermalSensor"
  },
  {
    "id": "042167F6D4AB",
    "label": "Waschküche",
    "time": "2022-09-23T09:22:06",
    "temperature": 23.4,
    "humidity": 52,
    "sensorClass": "rocks.konrath.weatherhub.ThermalSensor"
  },
  {
    "id": "115CCE323FAD",
    "label": "Wohnen",
    "time": "2022-09-23T09:23:45",
    "temperature": 22.8,
    "humidity": 60,
    "temperature2": 23.1,
    "temperature3": 22.7,
    "temperature4": 21.7,
    "humidity2": 46,
    "humidity3": 59,
    "humidity4": 49,
    "sensorClass": "rocks.konrath.weatherhub.ThermalMultiSensor"
  }
]
```

If a sensor delivers no value (shown as `---` in the portal), the corresponding field is `null`
(e.g. `"temperature": null`). Temperature-only sensors are returned as `ThermalSensor` with `"humidity": null`.
Labels may contain spaces and special characters.

Phone and sensor IDs must be alphanumeric; anything else is rejected with HTTP 400.
If the portal cannot be reached and no recent result is cached, an empty result is returned.

### Querying the history of a single sensor

```endpoint
http(s)://host:8080/sensorHistory/<phoneid>/<sensorid>
```

Returns the measurements of the last five days, grouped by measurement:

```application/json
{
  "id": "0305E29CC32E",
  "label": "Außen",
  "dataPointStreams": [
    {
      "name": "Temperatur",
      "unit": "C",
      "values": [
        { "time": "2022-09-23T09:24:26", "value": 6.5 }
      ]
    }
  ]
}
```

## Building

Requirements: Java 25 and Docker. Maven is provided via the wrapper.

```shell
# run tests and build the JVM application
./mvnw verify

# build the native executable inside a container (no local GraalVM needed)
./mvnw package -Dnative -Dquarkus.native.container-build=true
docker build -f src/main/docker/Dockerfile.native-distroless -t weatherhub-proxy .
```

The GitHub Action runs the tests and builds the native image for amd64 and arm64 on every push and
pull request. On pushes to `master` and on release tags it publishes the multi-arch image to Docker Hub
(repository secrets `DOCKER_USER` and `DOCKER_PASSWORD`, a Docker Hub access token) and to GHCR
(no secret needed). On pushes to `master` it also publishes this README as the description of the
Docker Hub repository; for that, the Docker Hub access token in `DOCKER_PASSWORD` needs the scope
"Read, Write, Delete". Dependabot opens weekly pull requests for Maven dependencies, GitHub Actions and
base images.

### Releasing

1. Set the version in `pom.xml` (e.g. `2.1.0`) and merge it into `master`.
2. Tag the commit (`v2.1.0` or `2.1.0`) and push the tag:

   ```shell
   git tag v2.1.0
   git push origin v2.1.0
   ```

The workflow checks that the tag matches the version in `pom.xml`, publishes the image as `2.1.0`, `2.1`
and `2` and creates a GitHub release with generated release notes. Alternatively, create the release in the
GitHub UI with a new tag `v2.1.0` or `2.1.0`; the workflow then builds the images and keeps the existing release.
If a tag build is missing, start it under *Actions → Maven and Docker build → Run workflow* with the tag
selected.

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
