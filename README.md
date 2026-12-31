# Market Service

Owns everything about SpaceTraders markets that changes: prices, their history and trade
opportunities. Ships and decisions are not its business: which ship flies where is the
planner's (automation-service).

Java 21 / Spring Boot 3 / MongoDB (Atlas in production, a container everywhere else).

**Status**: it stores and reads market prices (V-M-Pioneer-Trading/meta#480); nothing uses them
yet. It keeps their history until the game resets (meta#481). Until the scouts write here it takes over navigation-service's stored prices once a minute,
from `http://navigation-service:8080`, without a credential, so it cannot cause a game call. It keeps the trade opportunities between the markets of a system (meta#482), and reads the waypoints' coordinates from the same navigation-service, also without a credential, for their distance. It reads the game's supply chain once per universe through st-gateway, without a credential (meta#522).

| Route (under `/api/market/v1`) | Answer |
|---|---|
| `GET /waypoints/{symbol}/market` | A visitor: the stored market at any age, else 401. Signed in: stored if the game was asked within 60 s, else read live; `?forceRefresh=true` always live. |
| `GET /systems/{systemSymbol}/markets` | Every stored market of the system, for everybody; never a game call. |
| `GET /waypoints/{symbol}/goods/{goodSymbol}/history` | The price points of a good at a market, oldest first, the newest 1000 at most; stored only, for everybody. |
| `GET /systems/{systemSymbol}/goods/{goodSymbol}/history?from=&to=` | The same across a system's markets over a window (default: the last 24 hours), with each market's price in force at its start; 2000 points at most over all markets (plus each market's price in force at the start), then it starts later (`from` says when); stored only, for everybody. |
| `GET /goods/{goodSymbol}/supply-chain?system=` | What the good is made from, step by step, and what it is used for; with a system, which stored markets there export and import each good. `known: false` until the chain is stored; stored only, for everybody. |
| `GET /systems/{systemSymbol}/opportunities?limit=` | Goods cheaper at one market than another pays, largest difference first; 100 rows by default, 1000 at most; stored only, for everybody. |

## Running it

```sh
docker run -d --name market-mongo -p 127.0.0.1:27017:27017 mongo:8.0 --replSet rs0   # the store: a replica set, for transactions
docker exec market-mongo mongosh --quiet --eval "rs.initiate({_id:'rs0',members:[{_id:0,host:'localhost:27017'}]})"
./gradlew bootRun                                  # http://localhost:3006/health (needs the AUTH_* variables)
./gradlew test                                     # starts its own MongoDB container
./gradlew openapi                                  # regenerates openapi.json
```

| Variable | Meaning |
|----------|---------|
| `MONGODB_SRV_HOST` | Production only: the Atlas cluster's SRV host (host only, no scheme). TLS, and sign-in as the host's AWS role; there is no password. |
| `MONGODB_URI` | Used when no SRV host is set. Default `mongodb://localhost:27017`. |
| `ST_GATEWAY_URL` | st-gateway's base URL. Default `http://st-gateway:3002`, its name in production and compose; set it when running outside compose. |
| `AUTH_INTROSPECTION_URL` | Required. The full URL of auth-service's `/auth/v1/introspect`; the reset check reads the sibling `/auth/v1/status`. |
| `AUTH_INTROSPECTION_SECRET` | Required. The introspection caller secret. |
| `CORS_ALLOWED_ORIGIN` | Comma-separated browser origins for `/api/**`. Default `http://localhost:3000`. |

Health is `{"status":"ok","store":"up"}` or `"store":"down"`, always 200.

While the store hangs, a request that needs it is answered 503 after up to about 5 s (one read,
no retry).

## How it fits in

- Port 3006 on the services' shared bridge; no port is published on the host.
- Public paths: `/api/market/v1/*` and `/api/market/health`; `/health` on the container.
- It learns of a game reset from auth-service's public status and then empties its store.
- No other service depends on it to start. When its store is down it stays up and says so in
  its health answer.

Rules for changing it: [CLAUDE.md](CLAUDE.md). Tickets live in
[V-M-Pioneer-Trading/meta](https://github.com/V-M-Pioneer-Trading/meta/issues).
