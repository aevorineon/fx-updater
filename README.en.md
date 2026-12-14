## FXUpdater

<p align="center">
  <a href="https://github.com/aevorineon/fx-updater/">
    <img src="./doc/fx-updater.png" alt="FXUpdater" ">
  </a>
</p>

<p align="center">
FXUpdater is an automatic update launcher for JavaFX applications. It provides an integrated solution to solve the update and upgrade problems of applications based on the JavaFX framework and packaged as independent desktop applications.
</p>

<p align="center">
   <a target="_blank" href="https://github.com/aevorineon/fx-updater">
      <img src="https://img.shields.io/hexpm/l/plug.svg"/>
      <img src="https://img.shields.io/badge/build-maven-green"/>
      <img src="https://img.shields.io/badge/java-11%2B-%23F27E3F"/>
   </a>
</p>


> **Channel**: Maven Central stable releases | **Coordinates**: `io.github.lxwise:fx-updater`
> [![Maven Central](https://img.shields.io/maven-central/v/io.github.lxwise/fx-updater.svg)](https://central.sonatype.com/artifact/io.github.lxwise/fx-updater)

The complete v3 architecture, beginner walkthrough and configuration reference are maintained in the [Chinese README](README.md). See the [example index](examples/README.md) for copyable files.

## What ships

One Java 11+ runtime JAR, with JavaFX Controls supplied by the host. It includes the default Chinese/English window, CSS and independent Windows/Unix installation helpers. Examples and tests are excluded. Internal installation classes are implementation details.

## Integration

Add the dependency, put UTF-8 `fx-updater.properties` at the host resources root, then call `FXUpdater.init(YourApplication.class)` on the FX thread after business startup. Bind the manual update menu to `FXUpdater.checkUpdate()`, and close the updater from the host's stop lifecycle alongside business resources.

The client config describes the **current** application. The publisher's `release-draft.properties` describes the **next** version, shared `notes`, package files and ZIP layout. Generate `update.properties` with ReleaseTool; do not upload an unhashed draft. Notes are maintained in Properties, without a separate release-notes file.

## Run a complete example

[quick-start](examples/quick-start/) is a separately packaged JavaFX notepad with a local Nginx configuration. Follow the main README for the complete 1.0.0 → 1.1.0 procedure, including preservation of business data. GitHub, HTTPS, native installers, custom UI and CSS templates are linked in the example index.

## Build and release

```powershell
mvn test '-Dnginx.home=D:/develop/nginx-1.31.1'
mvn -Prelease verify -Dgpg.skip=true '-Dnginx.home=D:/develop/nginx-1.31.1'
```

Skipping GPG is only for local packaging checks. A real Central deployment requires signed artifacts, credentials and namespace authorization. The release profile uses manual Portal publishing. No Central upload is performed by these verification commands. See the main README for integration examples and platform validation limits.

Stable versions resolve from Maven Central without a snapshot repository. Choose a released version from the badge above and set it once in the host POM as `fx-updater.version`; reference `${fx-updater.version}` in the dependency. The Chinese README shows the complete configuration and derives publisher JAR paths from that same property. The runnable quick-start example keeps its concrete SDK version in one POM property.
