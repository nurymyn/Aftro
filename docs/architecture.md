# Aftro architecture

The [mobile implementation](https://github.com/nurymyn/Aftro/tree/feat/live-camera) uses Expo and React Native for the interface, Kotlin and Swift for platform camera features, and WebGL for the walkthrough.

FastAPI reads the catalog from PostgreSQL. The mobile implementation adds accounts, role checks, room storage, and a materials calculator. See the [current architecture](https://github.com/nurymyn/Aftro/blob/feat/live-camera/docs/architecture.md).
