# Multi-arch build: Go cross-compiles on the build machine, so the arm64 image (Oracle Ampere VM)
# builds fast without emulation.
FROM --platform=$BUILDPLATFORM golang:1.25 AS build
ARG TARGETOS TARGETARCH
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH go build -trimpath -ldflags="-s -w" -o /out/ancient ./cmd/ancient

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /out/ancient /ancient
ENV DATA_DIR=/data PORT=8080
VOLUME /data
EXPOSE 8080
USER nonroot
ENTRYPOINT ["/ancient"]
