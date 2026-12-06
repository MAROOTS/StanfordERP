# StanfordERP

StanfordERP is a modular monolith with a Spring Boot backend, PostgreSQL persistence, and a React frontend built with Vite. Frontend tooling and source files use JavaScript (JSX) rather than TypeScript.

## Local development

Start PostgreSQL from the repository root:

```sh
docker compose -f infra/docker-compose.yml up -d
```

Run the backend:

```sh
cd backend && mvn spring-boot:run
```

Run the frontend:

```sh
cd frontend && npm install && npm run dev
```

See [ADR 0001](docs/adr/0001-modular-monolith-and-rls.md) for the initial architecture decision.
