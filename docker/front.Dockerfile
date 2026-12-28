FROM nginx:stable-alpine
COPY docker/front.nginx.conf /etc/nginx/nginx.conf
# Fixed addresses from docker-compose.mac.yml, so the front starts even before the site does.
RUN mkdir -p /etc/nginx/slots \
 && echo 'server 172.30.0.40:3000;' > /etc/nginx/slots/web.conf \
 && echo 'server 172.30.0.25:8080;' > /etc/nginx/slots/api-gateway.conf \
 && nginx -t
