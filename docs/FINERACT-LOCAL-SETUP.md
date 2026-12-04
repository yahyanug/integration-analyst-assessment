# Apache Fineract Local Setup

A local Fineract environment is used due to frequent request timeouts encountered in the shared public demo environment.

## 1. Environment Setup

Start Docker Desktop and run the following commands using Git Bash:

```bash
git clone --branch develop --config core.autocrlf=input https://github.com/apache/fineract.git
cd fineract

docker pull apache/fineract:develop
docker tag apache/fineract:develop fineract:latest
docker compose -f docker-compose-postgresql.yml -f docker-compose-web-app.yml up -d
```

Ensure all required containers are running.

**Base URL:** `https://localhost:8443/fineract-provider/api/v1`

## 2. Troubleshooting

If the Fineract container fails to start due to missing PostgreSQL roles or databases:

```bash
winpty docker exec -it fineract-db-1 psql -U root -d postgres
```

Check existing roles and databases using `\du` and `\l`.

Create the following resources only if they do not exist:

```sql
CREATE USER postgres WITH LOGIN;
\password postgres

CREATE DATABASE fineract_tenants OWNER postgres;
CREATE DATABASE fineract_default OWNER postgres;

GRANT ALL PRIVILEGES ON DATABASE fineract_tenants TO postgres;
GRANT ALL PRIVILEGES ON DATABASE fineract_default TO postgres;

\l
\q
```

Use `FINERACT_DB_PASS` from `config/docker/env/postgresql.env` when prompted for the password.

Restart the Fineract container.

## 3. Dummy Data Setup

Import the provided Postman Collection and execute the required requests in the following order:

1. Retrieve available offices.
2. Verify IDR currency is enabled.
3. Check the `enable-business-date` configuration.
4. Enable business date functionality if disabled.
5. Initialize the business date if not available.
6. Retrieve and verify the business date.
7. Create a dummy client.
8. Create a loan product.
9. Retrieve customer and loan product details.
10. Calculate the loan repayment schedule.

Use the generated client and product IDs for loan simulation.

Ensure that customer registration and loan simulation dates are consistent with the CBS business date.

Refer to the Postman Collection for API endpoints, authentication, headers, and request payloads.