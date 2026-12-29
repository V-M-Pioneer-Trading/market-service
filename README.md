# Market Service

Owns everything about SpaceTraders markets that changes: prices, their history and trade
opportunities. Ships and decisions are not its business: which ship flies where is the
planner's (automation-service).

Java 21 / Spring Boot 3 / MongoDB (Atlas in production, a container everywhere else).

**Status**: this commit holds the agent docs only. The service arrives by pull request, first
empty (V-M-Pioneer-Trading/meta#479), then with market prices (meta#480), price history
(meta#481) and trade opportunities (meta#482).

## How it fits in

- Port 3006 on the services' shared bridge; no port is published on the host.
- Public paths: `/api/market/v1/*` and `/api/market/health`; `/health` on the container.
- It learns of a game reset from auth-service's public status and then empties its store.
- No other service depends on it to start. When its store is down it stays up and says so in
  its health answer.

Rules for changing it: [CLAUDE.md](CLAUDE.md). Tickets live in
[V-M-Pioneer-Trading/meta](https://github.com/V-M-Pioneer-Trading/meta/issues).
