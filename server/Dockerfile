# Built from the repository root (server/docker-compose.yml sets context: ..), because the API
# reuses electron/season.cjs.
FROM node:24-alpine
RUN apk add --no-cache tzdata
ENV NODE_ENV=production TZ=Europe/Berlin
WORKDIR /app
COPY server/package.json server/package-lock.json ./server/
RUN cd server && npm ci --omit=dev && npm cache clean --force
COPY electron/season.cjs ./electron/season.cjs
COPY server/src ./server/src
USER node
WORKDIR /app/server
EXPOSE 3000
CMD ["node", "src/index.js"]
