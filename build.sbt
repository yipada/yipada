// Root build that delegates to backend
ThisBuild / scalaVersion := "3.9.0"

// Reload the build automatically when build files change
Global / onChangedBuildSource := ReloadOnSourceChanges

lazy val backend = RootProject(file("backend"))

lazy val yipada = project
  .in(file("."))
  .settings(name := "yipada-workspace")
  .aggregate(backend)
