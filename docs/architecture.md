# Aftro architecture

## Mobile client

React Native and Expo provide the Android and iPhone interface. The mobile
app receives a bearer session with the account's ID, name and role from
FastAPI. The token lives in memory and is revoked on online sign-out. A
local password verifier allows offline sign-in to the room tools.
The backend reads the current role from PostgreSQL on every protected request.

The measurement flow projects the center of
the live camera onto the floor using estimated phone height, gravity and
magnetic heading. Three corners produce two adjacent edges for a rectangular
room. The manual path supports editing or entering all three room dimensions.

Development builds also capture walls with Kotlin and ARCore on Android or
Swift and RoomPlan on LiDAR-equipped iPhones. The local WebGL renderer uses
the measured outline and applies a selected finish. The FastAPI materials
endpoint validates measurements and calculates floor and wall areas with
a 10% allowance on flooring. The app has a local estimate for offline use.

## Offline rooms and PostgreSQL

The app saves the room and complete outline on the phone. Signed-in mobile
sessions also save that snapshot to PostgreSQL with the selected finish and
furniture. Users can reopen their own snapshot from Profile. Admins can
search and inspect the room summaries. The app can export a
versioned JSON file for the Windows Python importer, which stores an
independent copy under `aftro_offline_rooms`.

See [the coursework demo](practical-work.md) for login, role and calculation checks.
