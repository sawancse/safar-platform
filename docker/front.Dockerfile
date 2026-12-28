FROM nginx:stable-alpine
COPY docker/front.nginx.conf /etc/nginx/nginx.conf
COPY docker/front.services /etc/nginx/front.services
# Fixed addresses, so the front starts even before the site does. Idle connections close before
# the servers behind drop them (Node does after 5 s).
RUN mkdir -p /etc/nginx/slots /etc/nginx/services \
 && grep -v '^#' /etc/nginx/front.services | while read -r name port ip; do \
      echo "server $ip:$port;" > /etc/nginx/slots/$name.conf; \
      printf 'upstream %s { include /etc/nginx/slots/%s.conf; keepalive 32; keepalive_timeout 4s; }\nserver { listen %s; location / { proxy_pass http://%s; } }\n' \
        "$name" "$name" "$port" "$name" > /etc/nginx/services/$name.conf; \
    done \
 && nginx -t
