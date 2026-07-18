# Образ для http://localhost:3000 (nginx в infra/docker-compose). После правок: compose build frontend.
FROM node:20-alpine AS build
WORKDIR /app
ARG VITE_API_BASE_URL=
ARG VITE_2GIS_MAPS_API_KEY=
ARG VITE_2GIS_STYLE_ID=a3cb171e-51b8-40a6-94e2-1bfcaf918aed
ARG VITE_SMS_STUB_CODE=
ENV VITE_API_BASE_URL=$VITE_API_BASE_URL
ENV VITE_2GIS_MAPS_API_KEY=$VITE_2GIS_MAPS_API_KEY
ENV VITE_2GIS_STYLE_ID=$VITE_2GIS_STYLE_ID
ENV VITE_SMS_STUB_CODE=$VITE_SMS_STUB_CODE

COPY package.json package-lock.json* ./
RUN npm install
COPY . .
RUN npm run build

FROM nginx:alpine
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx/nginx.conf /etc/nginx/nginx.conf
COPY nginx/default.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
