# Builds the three images for a release, see .github/workflows/server-publish.yml.
# In one go, so that the servers are compiled once.
#
#   docker buildx bake -f docker/bake.hcl

variable "VERSION" {
  default = "dev"
}

variable "GIT_SHA" {
  default = ""
}

group "default" {
  targets = ["admin-server", "api-server", "frontend"]
}

target "image" {
  matrix = {
    image = [
      { name = "admin-server", description = "Yipada admin server: dashboard API" },
      { name = "api-server", description = "Yipada flag server: flag evaluation and live updates" },
      { name = "frontend", description = "Yipada dashboard, and the proxy in front of both servers" },
    ]
  }
  name       = image.name
  context    = "."
  dockerfile = "docker/${image.name}.Dockerfile"
  platforms  = ["linux/amd64", "linux/arm64"]
  args       = image.name == "frontend" ? {} : { VERSION = VERSION }
  labels = {
    "org.opencontainers.image.source"      = "https://github.com/yipada/yipada"
    "org.opencontainers.image.description" = image.description
    "org.opencontainers.image.licenses"    = "Apache-2.0"
    "org.opencontainers.image.version"     = VERSION
    "org.opencontainers.image.revision"    = GIT_SHA
  }
  # GitHub shows the description from here for images with several platforms
  annotations = ["index:org.opencontainers.image.description=${image.description}"]
  output      = ["type=oci,dest=dist/${image.name}.tar"]
}
