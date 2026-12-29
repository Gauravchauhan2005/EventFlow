FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG VITE_ORDER_API_URL=http://localhost:8081
ARG VITE_INVENTORY_API_URL=http://localhost:8082
ARG VITE_PAYMENT_API_URL=http://localhost:8083
ARG VITE_NOTIFICATION_API_URL=http://localhost:8084
ENV VITE_ORDER_API_URL=$VITE_ORDER_API_URL
ENV VITE_INVENTORY_API_URL=$VITE_INVENTORY_API_URL
ENV VITE_PAYMENT_API_URL=$VITE_PAYMENT_API_URL
ENV VITE_NOTIFICATION_API_URL=$VITE_NOTIFICATION_API_URL
RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
