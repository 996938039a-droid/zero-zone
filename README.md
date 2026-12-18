# Zero Zone

Real-world battle royale for Android. Look through the phone camera, aim at other players, and
shoot. Everyone in the match is inside a GPS circle that keeps shrinking; stand outside it too long
and you are eliminated. Pick up weapons, armor and health at real coordinates inside the circle.

## How it works

- **App** (`app/`): Kotlin, Jetpack Compose, CameraX. Aiming uses GPS position plus the phone's
  compass heading; there is no image recognition and the camera feed is never recorded.
- **Server** (`supabase/functions/game/`): one Supabase Edge Function that owns all rules (hits,
  health, zone, loot, eliminations). Phones only report position and heading, and display state.
  Rules are in `logic.ts` (unit-tested) and the actions in `index.ts`.
- **Database**: Postgres tables `matches`, `players`, `loot` with row-level security and no public
  policies, so the public key can only reach the `game` function.

## Get the APK

Every push to `main` builds a debug APK with GitHub Actions. Open the repo's **Actions** tab, pick the
latest "Build APK" run, and download `zero-zone-debug-apk`. Unzip it and install `app-debug.apk` on an
Android phone (allow "install unknown apps" for your browser or files app).

## Playing

1. Everyone installs the APK, allows camera and precise location, and ticks the safety box.
2. One person taps **Create match** and shares the 6-letter code. Others tap **Join match**.
3. The host stands in the middle of the play area, sets the radius and taps **Start**.
4. 60 seconds of grace: walk into the circle and look for loot (weapons stay locked, no zone damage).
5. Aim with the crosshair and tap **FIRE**. Hold the green button near loot for 2 seconds to collect.
6. Last player alive wins.

## Current limits (prototype)

- Minimum 2 players to start (`MIN_PLAYERS` in `index.ts`; use 4 for real games).
- Healing items apply instantly on pickup; no separate use time.
- Hit angle is capped at 15 degrees and needs GPS accuracy of 20 m or better; expect misses at close range.
- The map is a simple radar, not a street map.
- Phones poll the server once a second. Free Supabase plans pause after a week of inactivity.

## Safety

Play only in safe open areas (parks, campuses), away from roads, water and private property.
Weapon fire locks above jogging speed. Never carry or point anything that looks like a weapon;
the game needs only phones.
