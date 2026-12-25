# Stage 1: build the dashboard
# Runs on the machine that builds: the output is the same for every platform
FROM --platform=$BUILDPLATFORM node:24-alpine AS builder
WORKDIR /app
COPY frontend/package.json frontend/package-lock.json frontend/
RUN cd frontend && npm ci
COPY api-spec/ api-spec/
COPY frontend/ frontend/
# VITE_API_URL stays empty so the browser calls the API on the same origin
RUN cd frontend && npm run build

# Stage 2: serve it with nginx, proxying API calls to the backend containers
FROM nginx:1.30-alpine-slim
# Security fixes that are newer than the base image
RUN apk upgrade --no-cache
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/frontend/dist /usr/share/nginx/html
EXPOSE 80
