# CLAUDE.md — contributor and agent notes

Working notes for changing this service. What it is and how it fits in is in
[README.md](README.md); this file is the map and the rules.

The rules below were set before the code (V-M-Pioneer-Trading/meta#479). Where a rule names
something that is not there yet, the pull request that adds it follows the rule.

## Commands

| Command | Use |
|---------|-----|
| `./gradlew test` | Full suite. This is also the typecheck: Java has no separate one. Needs Docker: the tests start their own MongoDB container. |
| `./gradlew openapi` | Regenerate the committed `openapi.json` (CI fails on any diff). Not part of `test`. |
| `./gradlew bootRun` | Run locally on 3006 against a MongoDB replica set on `localhost:27017` (README). |

## Module map

Package root `de.vnm.market`. The pull request that adds a file adds its row.

| File | Owns | Depends on |
|------|------|------------|
| `MarketServiceApplication` | Boot entry; Spring Boot's Mongo auto-configuration is off | |
| `api/MarketController` | `GET /api/market/v1/waypoints/{symbol}/market`, `GET /api/market/v1/systems/{systemSymbol}/markets` and the two price history reads, `…/waypoints/{symbol}/goods/{goodSymbol}/history` and `…/systems/{systemSymbol}/goods/{goodSymbol}/history`, `…/systems/{systemSymbol}/opportunities` and `…/goods/{goodSymbol}/supply-chain`, all `@AllowPublic` | `service/MarketService`, `service/PriceHistoryService`, `service/OpportunityService`, `service/SupplyChainService` |
| `service/SupplyChainService` | The supply chain: one game read when the current universe's chain is missing (none before a reset date is stored), a pause of 1 min doubling to 1 h after a failed game read or save, gone once there is nothing to read; the read, stored only: breadth first, each good once, at most 20 steps and 200 goods | `client`, `repository` |
| `repository/SupplyChainRepository` | The `supply_chain` collection: one document, the chain and the reset date it was read for | the `market` database bean |
| `config/SupplyChainConfig` | The 10 s timer (`market.supply-chain.enabled`, off only in tests) | `service` |
| `service/OpportunityService` | The opportunities read, stored only: limit 1 to 1000, distance added from the stored coordinates | `repository` |
| `service/WaypointCoordinates` | One pass reads the waypoint listing of each system that has a market without coordinates; never part of a price write | `client`, `repository` |
| `client/WaypointClient` | navigation-service's stored waypoint listing, without a credential, 5 s | |
| `config/WaypointCoordinatesConfig` | navigation-service's address and the timer, 60 s after the last pass (`market.waypoint-coordinates.enabled`, off only in tests) | `client`, `service` |
| `repository/OpportunityRepository` | The `opportunities` collection: which pairs there are, the recompute in the price transaction, its indexes, the snapshot read with both read times | the `market` database and client beans |
| `repository/WaypointRepository` | The `waypoints` collection: where each waypoint is | the `market` database bean |
| `service/PriceHistoryService` | The history reads, stored only: symbols and window checked; at most 1000 points for a market, 2000 for a system plus one earlier point per market; `lastSeenAt` is the stored price's `readAt` | `repository` |
| `service/MarketService` | Who gets the stored market and who a live read (visitor: stored or 401; session: stored if the game was asked within 60 s; `forceRefresh`: live); the system read is stored only | `client`, `repository` |
| `service/NavigationCopy` | One pass takes navigation-service's stored markets, one request at a time; newer wins; goes once the scouts write here | `client`, `repository` |
| `client/NavigationClient` | navigation-service's stored reads, without a credential, 5 s each; a row without `X-Read-At` is nothing | |
| `config/NavigationCopyConfig` | navigation-service's address; the copy's timer, 60 s after the last pass ended (`market.navigation-copy.enabled`, off only in tests) | `client`, `service` |
| `client/MarketJson` | The game's market object to `Market`; a price or volume that is not a whole number is a 502 | |
| `service/SingleFlight` | One game call per waypoint at a time; a caller who joins it waits at most 10 s, then 504 (copy) | |
| `service/Symbols` | Waypoint and system symbols checked before they are used (copy) | |
| `repository/MarketRepository` | The `markets` collection, and the one save rule: an answer without prices never replaces stored prices, an older one never a later one; prices, their history points and the market's opportunities are one transaction | the `market` database and client beans, `repository/PriceHistoryRepository`, `repository/OpportunityRepository` |
| `repository/PriceHistoryRepository` | The `price_history` collection, one document per changed price of a good at a market, its two indexes (made before the first write) and its two queries | the `market` database bean |
| `client/SpaceTradersClient` | The two game reads through st-gateway (`ST_GATEWAY_URL`): a waypoint's market with the caller's `Authorization` (copy, market part), and the supply chain without a credential; one INFO line per call | |
| `model/` | `Market`, `SystemMarkets`, the price history, the opportunities and the supply chain, as answered; `Position` of a waypoint | |
| `exception/` | `ApiException` and its problem-detail answers; a store failure is a 503 | |
| `api/HealthController` | `/health` and `/api/market/health`: `{"status":"ok","store":"up"\|"down"}`, always 200, from memory | `service/StoreProbe` |
| `service/StoreProbe` | Every 10 s, one read of `universe_state`; remembers whether it worked (`down` until the first success) | `repository` |
| `repository/UniverseStateRepository` | The `universe_state` document: which game reset the stored data belongs to and when it was emptied; empties every other collection; the reset lock (`resetTo`, `unlessReset`) | the `market` database bean |
| `service/UniverseResetWatcher` | Compares auth-service's `resetDate` with the stored one; empties the store, then stores the date | `client`, `repository` |
| `client/AuthStatusClient` | One tokenless read of auth-service's public status (navigation-service's, with the time limit also on the body) | |
| `config/UniverseResetConfig` | Derives the status URL from `AUTH_INTROSPECTION_URL`; the 60 s timer (`market.reset-watch.enabled`, off only in tests) | `client`, `service` |
| `config/MongoSettings` | Address, sign-in and limits of the store (`MONGODB_SRV_HOST`, else `MONGODB_URI`) | |
| `config/MongoConfig` | The `MongoClient` and `market` `MongoDatabase` beans; neither connects at startup | `MongoSettings` |
| `config/SchedulingConfig` | Turns timers on | |
| `config/OpenApiConfig` | What the spec says about itself, fixed for reproducible bytes | |
| `config/IntrospectionConfig` | The introspection client from `AUTH_INTROSPECTION_URL` and `_SECRET` (both required, read raw), its interceptor on every handler, the startup audit | `introspection` |
| `config/CorsConfig` | Browser access to `/api/**` from `CORS_ALLOWED_ORIGIN` | |
| `config/OneLine` (+ `resources/logback-spring.xml`) | Replaces control characters and line separators in every log message and exception text; stack frames keep their lines. Keep both converters when the logging config changes | logback, Spring Boot logging |
| `introspection/` | Asks auth-service what a bearer token carries, and the rules applied to the answer (copy) | |
| `introspection/web/` | The four declarations (`@IgnoreCredentials`, `@AllowPublic`, `@RequireSession`, `@RequireScope`), their interceptor and audit (copy) | `introspection`, `auth` |
| `auth/` | The verified `Session` and the request attributes it is handed over in (copy) | |

In tests, `support/TestEnvironment` gives every `@SpringBootTest` its environment.

### Dependency rules

- Layering is `api → service → {client, repository} → model/exception`. Never the reverse.
- No controller calls another controller, and no service calls another service.
- Only `client` performs HTTP, plus the introspection client's one call to auth-service. Only
  `repository` talks to MongoDB.
- `introspection` (who is calling) is a copy of navigation-service's and imports nothing from
  the rest of the service (its `web` adapter hands the caller over as `auth.Session`). Both copies are bound by meta's `fixtures/introspection.json`: a
  change starts there, then goes into both.

## Invariants

1. **Never ships or decisions.** No ship, hold, speed, fuel or credits per hour in a route, a
   document or a parameter. This service states facts about markets; the planner decides.
2. **It never calls SpaceTraders directly and holds no game token.** A live read goes through
   st-gateway with the caller's own `Authorization`, byte for byte, and only for a verified
   caller: a visitor never causes a game call. The one read the service makes on its own is the
   supply chain, once per universe, without `Authorization` (st-gateway then injects the game
   token and uses its `background` lane).
3. **The store may be down at any time, startup included.** Nothing on the startup path waits
   for MongoDB, index creation included. Both health paths answer 200 from memory and name the
   state of the store.
4. **No password.** In production the service signs in to Atlas as the host's AWS role
   (`MONGODB-AWS`). The address is plain configuration. Never set an `AWS_*` variable on the
   container: the driver would use it instead of the role.
5. **Tests never touch Atlas.** They run on a MongoDB container they start themselves and never
   take a store address from the environment.
6. **A game reset empties the store, and the check never calls the game.** The signal is
   `resetDate` in auth-service's public status. No stored date, or a later one: empty every
   collection except `universe_state` (and MongoDB's own `system.*`), then store the date, in
   this order. The same, an older, an absent or an unreadable date empties nothing. Game data is
   written only inside `unlessReset`, with the reset date read before the game call, and the game
   is never called inside it.
7. **Every collection holds data of the current universe only**, except `universe_state`. A
   collection that must survive a reset does not belong here without changing rule 6.
8. **Every handler declares exactly one credential requirement, on the handler method**, and a
   public mutation is refused at startup. A public read sends no header and needs no preflight.
9. **Limits are constants, not settings.** Timeouts, intervals and pool sizes are fixed in code.
10. **The last point of a good is its stored price.** Both are written by `MarketRepository.save`,
    in one transaction and inside `unlessReset`; nothing else writes prices or points. A point is
    added when a price differs from the stored one, and for every good of a row without points yet
    (stored before the history, or by an older image), which has none until its next save.
    History has no retention: it goes with the reset.
11. **A read time in the future freezes nothing.** More than a minute ahead of this server's clock,
    a stored time is neither later nor fresh, and a copied one is not taken. The next priced save of
    that market replaces it and deletes the market's points after the new read time if it is a live
    read, and only those from the future if it is a copy, which may be old.

12. **An opportunity is two stored prices, never ships.** A good is bought where its type is
    `EXPORT` or `EXCHANGE` and sold where it is `IMPORT` or `EXCHANGE`; two different markets, a
    difference above zero, no other row. A priced save recomputes the pairs of that market only,
    in its transaction, and writes only rows that differ. Read times and distance are joined on
    reading, never copied into a row. A row names both systems; only one system is paired so far.
13. **Waypoint coordinates outlive the copy.** `client/WaypointClient`, `service/WaypointCoordinates`
    and `config/WaypointCoordinatesConfig` read navigation-service's stored listing
    (`GET /api/navigation/v1/systems/{system}/waypoints`, no credential, so never a game call) and
    are not part of the copy of meta#480: removing the copy leaves them, and `support/StubNavigation`.
    An unknown distance is absent, never 0.

---

**This file is updated in the same PR as the change it describes.** A module map or a rule
that lags the code is worse than none, because the next reader will trust it.

## Agent skills (heinzelwerk)

- **Precedence**: for heinzelwerk team work, these pointers override any other agent-skills block in this file.
- **Issue tracker**: GitHub issues, one tracker for the workspace in V-M-Pioneer-Trading/meta. See `docs/agents/heinzelwerk/issue-tracker.md` before creating, reading, or labelling issues.
- **Triage labels**: the five canonical labels, defined in meta only. See `docs/agents/heinzelwerk/triage-labels.md` before applying any label.
- **Domain docs**: multi-context workspace, one context per repo; map in `../meta/GLOSSARY-MAP.md`. Read `docs/agents/heinzelwerk/domain.md` before exploring code or naming anything.
- **Team rules**: read `docs/agents/heinzelwerk/team.md` before any team task.
- **Out of scope**: see `../meta/docs/agents/heinzelwerk/out-of-scope.md` before proposing or triaging discovered work.
- **Repo map**: see `docs/agents/heinzelwerk/repo-map.md` when locating code.
- **Learnings**: read `../meta/docs/agents/heinzelwerk/learnings.md` before starting any task.
- **Sibling paths** (workspace mode only): `../<repo>/…` above is relative to this repo's main checkout, i.e. the workspace folder. From a task worktree (`.claude/worktrees/<x>`), resolve it as `$(cd "$(git rev-parse --git-common-dir)/../.." && pwd)/<repo>/…`.
