FROM --platform=$BUILDPLATFORM golang:1.27-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY *.go ./
COPY migrations ./migrations
COPY admin ./admin
ARG TARGETARCH
ARG VERSION=dev
RUN CGO_ENABLED=0 GOARCH=$TARGETARCH go build -p 2 -trimpath -ldflags "-X main.version=$VERSION" -o /byosreal .
RUN mkdir -m 700 /media-store

FROM alpine:3.23
COPY --from=build /byosreal /usr/local/bin/byosreal
COPY --from=build --chown=10001:10001 /media-store /photos
ENV MEDIA_DIR=/photos LISTEN=:8080
USER 10001:10001
ENTRYPOINT ["/usr/local/bin/byosreal"]
