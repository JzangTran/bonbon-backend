# bonbon-backend

Two services in one repository:

| Folder | Service | What it does |
|---|---|---|
| `core/` | Spring Boot 4, Java 21 | The platform: accounts, shops, menus, orders, payments, chat, admin. Everything the apps and the web call. |
| `insight/` | Python 3.13, FastAPI | Behaviour analysis: reads what customers do (`activity.events`) and what they order, and answers core. |

Insight sits behind core. Only core calls it, over the private network with a shared token (`X-Internal-Token`); it has no
public route and the apps never reach it. Both use the same PostgreSQL: core owns every table and its migrations (Flyway), and
insight only reads them.

## Run

```bash
cd core && ./mvnw spring-boot:run          # core on :8080
cd insight && pip install -e '.[dev]' && uvicorn insight.app:app --reload --port 8000
```

Insight reads `INSIGHT_DATABASE_URL` (default `postgresql://bonbon:bonbon@localhost:5432/bonbon`) and `INSIGHT_INTERNAL_TOKEN`.

## Test

```bash
cd core && ./mvnw verify
cd insight && pytest && ruff check . && ruff format --check .
```

`demo-data/` (seed scripts and SQL) and `load-test/` (k6) work against core.
