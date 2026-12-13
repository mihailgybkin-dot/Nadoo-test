# Образ для http://localhost:3000 (nginx в infra/docker-compose). После правок: compose build frontend.
FROM node:20-alpine AS build
WORKDIR /app
ARG VITE_API_BASE_URL=
ARG VITE_2GIS_KEY=
ARG VITE_2GIS_MAPS_API_KEY=
ARG VITE_2GIS_STYLE_ID=a3cb171e-51b8-40a6-94e2-1bfcaf918aed
ARG VITE_METRIKA_ID=
ARG VITE_VKID_APP_ID=54668706
ARG VITE_VKID_REDIRECT_URL=https://app.nadoo.ru/
ENV VITE_API_BASE_URL=$VITE_API_BASE_URL
ENV VITE_2GIS_KEY=$VITE_2GIS_KEY
ENV VITE_2GIS_MAPS_API_KEY=$VITE_2GIS_MAPS_API_KEY
ENV VITE_2GIS_STYLE_ID=$VITE_2GIS_STYLE_ID
ENV VITE_METRIKA_ID=$VITE_METRIKA_ID
ENV VITE_VKID_APP_ID=$VITE_VKID_APP_ID
ENV VITE_VKID_REDIRECT_URL=$VITE_VKID_REDIRECT_URL

COPY package.json package-lock.json* ./
RUN npm install
# CACHEBUST из deploy-скрипта сбрасывает слой COPY, если BuildKit иначе кэширует исходники.
ARG CACHEBUST=1
COPY . .
# VITE_2GIS_KEY — основное имя; старое VITE_2GIS_MAPS_API_KEY остаётся запасным, без значения в репозитории.
RUN if [ -z "$VITE_2GIS_MAPS_API_KEY" ]; then export VITE_2GIS_MAPS_API_KEY="$VITE_2GIS_KEY"; fi; npm run build

FROM nginx:alpine
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx/nginx.conf /etc/nginx/nginx.conf
COPY nginx/default.conf /etc/nginx/conf.d/default.conf
COPY nginx/csp-report-only.conf /etc/nginx/snippets/csp-report-only.conf
RUN chown -R nginx:nginx /usr/share/nginx/html /var/cache/nginx /var/log/nginx \
    && touch /var/run/nginx.pid && chown nginx:nginx /var/run/nginx.pid
USER nginx
EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
