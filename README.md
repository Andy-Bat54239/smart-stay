# SmartStay · Auberge Le Philo

AI-Based Hostel Management System for Auberge Le Philo (Port-Gentil, Gabon).

| Folder | What | Stack |
|---|---|---|
| [`frontend/`](frontend/README.md) | Web app for guests and staff (EN/FR, FCFA) | Vite · React 18 · TypeScript · Tailwind 4 |
| [`backend/`](backend/README.md) | REST API | Java 25 · Spring Boot 4.2 · PostgreSQL 18 · Flyway |
| [`ai/`](ai/README.md) | Occupancy forecasting and Philo, the virtual assistant (Claude), called by the backend only | Python 3.12 · FastAPI · numpy · Anthropic SDK |

## Run locally

```bash
docker compose up -d                                        # PostgreSQL (5442), Mailpit (http://localhost:8025), AI service (8090)
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev   # API on http://localhost:8088
cd frontend && npm install && npm run dev:api               # web app on the API (npm run dev: demo data)
```

The assistant needs an Anthropic API key in `.env` (`ANTHROPIC_API_KEY=…`, see `.env.example`; restart the AI
service with `docker compose up -d ai`). Without one it says it is offline and offers the reception.

`npm run dev` keeps the built-in demo data, as on Vercel; `npm run dev:api` uses the backend (see
[frontend/README.md](frontend/README.md#demo-data-or-the-real-api)).

## Deployment

The frontend deploys to Vercel from `frontend/`. The Vercel project's **Root Directory** must be set to `frontend`.
The backend is local only for now.
