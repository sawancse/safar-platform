# Admin panel (./admin): a static build behind nginx, never the Vite dev server.
FROM node:24-slim AS build
WORKDIR /app
COPY admin/package.json admin/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY admin/ ./
RUN npm run build

FROM nginx:stable-alpine
COPY docker/admin.nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
