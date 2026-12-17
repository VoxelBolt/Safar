# Safar — project handoff for an AI collaborator

This document describes the repository as it currently stands. Treat the source code and the latest Git state as authoritative; this is an evolving MVP, and some behavior is still under field validation.

## 1. Product purpose

Safar is an Android public-transport tracking MVP. Passengers can select routes and see active vehicles and temporary passenger-presence markers on a map. Drivers can share their live location, manage a work session, and let passengers see the vehicle's current position. The application also includes registration/login, favorites, profile and work-history/statistics flows.

The product is being developed incrementally. Its most active engineering concern in this working copy is GPS accuracy, responsiveness, and the quality of diagnostic evidence for the driver and passenger location markers.

## 2. Technology and build

- One Android application module: `:app`; package and namespace `com.safar.app`.
- Kotlin, Jetpack Compose, AndroidX Navigation and ViewModels/StateFlow.
- Android fused location provider, Android motion sensors, and a foreground location service for driver tracking.
- MapLibre Android OpenGL SDK 13.6.1 for maps.
- Supabase Kotlin client for authentication, PostgREST, database RPCs, and Realtime/WebSocket transport. Ktor OkHttp/WebSockets are used by the client stack.
- A manual dependency container in `AppContainer`; there is no DI framework.
- Backend SQL migrations are in `backend/migrations`.
- Current configured versions: Android Gradle Plugin 9.4.0, Kotlin/Compose plugin 2.4.0, Gradle Wrapper 9.6.0, `compileSdk`/`targetSdk` 37, `minSdk` 26. App version is 0.1.8 (versionCode 9).
- Debug Supabase values come from `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY` environment variables or Gradle properties. Release configuration explicitly requires both values. Do not put credentials in source control.

This checkout currently has `gradle/wrapper/gradle-wrapper.properties`, but does **not** have `gradlew`, `gradlew.bat`, or `gradle-wrapper.jar`; wrapper commands therefore cannot run. On the present Windows workstation, Gradle 9.6.0 and Android Studio JBR are already installed here:

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
& 'C:\Users\abdul\.gradle\wrapper\dists\gradle-9.6.0-bin\42k10rwplmzkhuboz9kdazi7s\gradle-9.6.0\bin\gradle.bat' :app:compileDebugKotlin --offline --no-daemon
& 'C:\Users\abdul\.gradle\wrapper\dists\gradle-9.6.0-bin\42k10rwplmzkhuboz9kdazi7s\gradle-9.6.0\bin\gradle.bat' :app:testDebugUnitTest --offline --no-daemon
```

These absolute paths are workstation-specific; verify them on another machine. Do not install tools or restore the wrapper without authorization. Do not run `assembleDebug` or create an APK unless the user specifically requests it. Build/test tasks may create local Gradle/Kotlin cache files.

## 3. Repository map

### Android source

- `app/src/main/java/com/safar/app/MainActivity.kt`, `ui/SafarApp.kt`: app entry and composition root.
- `ui/navigation/SafarDestination.kt`, `SafarNavHost.kt`: language, role, registration/login, and passenger/driver navigation.
- `ui/onboarding/OnboardingState.kt`, `OnboardingViewModel.kt`, `OnboardingScreens.kt`: onboarding, identity, role-specific registration/login state and screens.
- `ui/screens/MainInterfaces.kt`: main passenger and driver flows, route selection, map screen composition, driver work controls and summary/profile surfaces.
- `ui/screens/PassengerMapView.kt`: MapLibre setup, route and marker GeoJSON, local blue location marker, marker animations, rendered-frame feature query and map lifecycle.
- `ui/screens/PassengerMapViewModel.kt`: passenger route/vehicle state, location updates, Realtime subscriptions, nearest-vehicle/ETA refresh, passenger presence publishing, and boarding-candidate logic.
- `ui/screens/DriverViewModel.kt`: driver-facing state, route/session and Realtime coordination.
- `ui/screens/Stage08Screens.kt`: profile, favorites, statistics and diagnostic controls/report export.
- `ui/screens/VehicleLocationStabilizer.kt`, `VehicleMarkerFreshness.kt`, `PassengerLocationVisibility.kt`, `NearestVehicleCalculator.kt`: passenger map support policies/calculations.
- `ui/screens/ProfileViewModel.kt`, `FavoriteViewModel.kt`, `StatisticsViewModel.kt`: focused screen state.
- `data/location/LocationProvider.kt`: platform-neutral location abstractions and `LocationSample`/filter diagnostic models; also contains `LocationStabilizer`.
- `data/location/AndroidLocationProvider.kt`: fused/platform GPS feed, motion evidence, raw sample creation and strict/display filtering.
- `data/location/DriverLocationService.kt`: long-lived foreground driver tracking and publishing, connectivity handling and pending fixes.
- `data/location/PendingDriverLocationQueue.kt`: durable queue used to retry accepted driver fixes after connectivity returns.
- `data/location/TravelDirectionEstimator.kt`: estimates a stable heading from a sustained coherent GPS path.
- `data/location/GpsDiagnosticLog.kt`: asynchronous local diagnostic CSV writer, bounded queue/file handling, event IDs/counters, session control and exports.
- `data/location/GpsDiagnosticReport.kt`: session report generation from captured CSVs (HTML, summary CSV, SVG charts and raw CSV copies).
- `data/realtime/RealtimeTransport.kt`, `RealtimeRetryPolicy.kt`: Realtime interface/implementation and retry policy.
- `data/remote/ApiClient.kt`, `SafarApi.kt`, `SupabaseClientProvider.kt`, `SupabaseSafarApi.kt`, `ApiModels.kt`: remote API, Supabase client and mapping.
- `data/repository/*`: repository implementations separating UI/domain code from remote calls.
- `domain/model/Models.kt`, `WorkSessionTimer.kt`, `domain/repository/Repositories.kt`: domain entities, work-session timing and repository interfaces.
- `di/AppContainer.kt`: singleton/manual dependency graph.
- `ui/theme/*`: Compose theme resources.
- `app/src/main/res/values*`: localized strings (default, English, Tajik); drawable/mipmap assets contain app branding.
- `app/src/main/AndroidManifest.xml`: location/network/notification/foreground-service permissions and `DriverLocationService` declaration.

### Backend and project configuration

- `backend/migrations/`: schema, RLS/policies, RPCs, Realtime publication/state, location batching, registration/login rules, favorites, work sessions/statistics, passenger presence and later repairs. Migrations are incremental; inspect their ordering and content before changing database assumptions.
- `settings.gradle.kts`, root `build.gradle.kts`, `app/build.gradle.kts`: repositories, plugins, Android configuration and dependencies.
- `gradle/wrapper/gradle-wrapper.properties`: records the intended Gradle 9.6.0 distribution. The launcher scripts and wrapper JAR are absent in this checkout, which is why the direct local Gradle path above was used.
- `PROJECT_INVENTORY.json`: inventory artifact; inspect before relying on it as a complete or current architecture specification.

## 4. Implemented behavior (as evidenced by current code)

- Passenger and driver onboarding flows, role-specific registration/login, profile update/sign-out paths.
- Passenger route selection and route/vehicle loading; live vehicle and passenger-presence updates use route-scoped Supabase Realtime, with snapshot/poll/recovery paths in the ViewModels.
- Vehicle favorites and profile/statistics/history surfaces.
- Driver work sessions (start/pause/resume/finish) and location reporting. A foreground location service continues tracking in the background when permissions allow; accepted locations can queue locally during an outage and later be submitted in order.
- Passenger presence is published for the selected route and removed when no longer applicable, including when the passenger is confirmed aboard.
- Passenger nearest-vehicle selection uses straight-line geodesic distance. `NearestVehicleCalculator` estimates ETA from a fixed average speed of 25 km/h; it is not a traffic-aware route ETA.
- Passenger `updateBoardingState` uses proximity, GPS accuracy, repeated fixes and aligned passenger/vehicle motion before setting `boardedVehicleId`; it clears the waiting marker on confirmation. Treat false positives/negatives as a field-validation concern.

## 5. GPS, filtering, and marker rendering

`AndroidLocationProvider` shares the Android location feed and carries wall-clock and monotonic timestamps, accuracy, speed/bearing when available, motion evidence and diagnostic identifiers. GPS request configuration lives there; preserve it unless a task explicitly authorizes a change.

There are separate stateful `LocationStabilizer` instances/purposes:

- The strict tracking filter supplies driver tracking/odometer and server-published accepted fixes. It is configured with `requiredConsecutiveMovingSteps = 2` in this working copy.
- The display filter supplies the local blue marker and is configured with `requiredConsecutiveMovingSteps = 3`; it permits coarse fixes to seed a visible dot but requires more accurate fixes for movement.
- Passenger-side remote vehicle markers pass through `VehicleLocationStabilizer`, which limits physically implausible jumps; it does not route-snap the marker.

These parameter values have changed during development, and the original motivation for swapping historical strict/display confirmation counts was not established. Do not infer that one value is correct from the failing test alone. The known test failure is described below.

`PassengerMapView.kt` animates the own blue marker (existing animation duration is 650 ms in the code paths discussed during the GPS work), and handles external vehicle/passenger marker rendering and heading. A new target can cancel an active tween. The user-visible render is asynchronous relative to a ViewModel update or GeoJSON source update.

## 6. GPS diagnostic system

The diagnostics are development/test tooling and contain precise local GPS coordinates. They are not sent to Supabase. Keep this data on-device and only as long as needed for testing.

The existing pipeline records raw measurements and filter decisions with distinct sample/filter/decision IDs; it distinguishes roles and strict/display filter kinds. Later telemetry records ViewModel updates, GeoJSON source application, animation start/cancel/end, and MapLibre completed-frame samples. Frame samples are obtained from the rendered feature geometry after a map-render callback/query; this is geometry returned by MapLibre, not a physical measurement of the screen pixel center or proof that a human saw the frame.

`GpsDiagnosticLog` writes through a bounded asynchronous writer, maintains event sequence/loss counters and size limits, supports GPS/events CSV export and report ZIP export, and has enable/stop controls in the diagnostic/profile surface. Stopping a capture asynchronously creates a session report. The report contains:

- `report.html`, driver/passenger detail pages, `summary.csv`, `thresholds.txt`;
- SVG graphs for track, latency, marker speed, jitter and frame intervals;
- `raw-gps.csv` and `raw-events.csv` copied into the session report directory.

Stationary sections can be explicitly marked in the diagnostic surface. Without an explicit mark, the report uses an accelerometer/speed heuristic and labels the result approximate. An explicit mark still depends on the tester keeping the handset physically still. Alert thresholds are preliminary development heuristics, not product SLOs. Reports omit unmeasurable values rather than inventing them; sparse sessions can have empty charts/statistics.

## 7. Known issues and limitations

- Last verified checks in this working copy: `:app:compileDebugKotlin --offline --no-daemon` succeeds. `:app:testDebugUnitTest --offline --no-daemon` runs 42 tests and has one known failure: `LocationStabilizerTest.strictFilterTracksConsecutivePlausibleMovementWithoutAcceptingOneOffJump`, assertion at `app/src/test/java/com/safar/app/data/location/LocationStabilizerTest.kt:178`. The expected behavior in that test conflicts with the current confirmation count/acceptance timing. Do not “fix” it by changing the assertion or production filter without first reconciling the intended contract.
- GPS behavior, battery/provider differences, MapLibre rendered samples, boarding detection and full report export still need device/field validation; host compilation is not a substitute.
- MapLibre feature geometry is a strong render-pipeline observation, not GPU pixel sampling. The current CSV/report should be interpreted with that boundary in mind.
- Stationary identification can be heuristic and susceptible to GPS noise; a manually marked test segment is better but not proof of no physical handset movement.
- ETA is a straight-line-distance estimate at a fixed average speed, not route/traffic-aware.
- Build configuration requires a configured Supabase URL/publishable key for release. A debug build can be compiled with blank values, but runtime Supabase operations need valid configuration.
- Current local Git `origin` has been observed pointing at `https://github.com/VoxelBolt/MVPProject.git`, while the intended repository is `https://github.com/VoxelBolt/Safar.git`. Verify remotes before any future push; do not assume `origin` is correct.

## 8. Current development state and recent work

This checkout has a substantial mixed working tree: staged, unstaged and untracked changes exist across GPS/location, registration/login, Realtime, screens, strings, app branding and backend migrations. Some changes predate the GPS diagnostic work, and Git history did not establish a clean separation. Preserve all of them. Never restore, clean, reset, stash, or overwrite another change unless the user explicitly asks and the exact impact is clear.

Recent functional areas in the current diff include GPS sample/filter telemetry, ViewModel/map/animation/frame correlation, local session reports and stationary-section controls; registration/login rules and repairs; driver background location and reconnect/pending-fix handling; route/presence Realtime; and passenger boarding/favorite/profile flows. Read the code and Git diff for exact current behavior before further edits.

The last task also recorded the test/build results above. No APK was built as part of the GPS diagnostic work.

## 9. Sensible next work

1. Install/run on test devices and collect marked stationary plus walking/vehicle traces for both roles; export report ZIPs and verify sample/decision/ViewModel/map/frame linkage and loss counters against the CSVs.
2. Review report validity, edge cases and any real trace anomalies before changing GPS thresholds, intervals or animations.
3. Decide and document the intended strict/display movement-confirmation contract, then update the failing test or implementation only after that product/engineering decision.
4. Continue incremental validation of registration/login, background driver tracking, Realtime recovery, waiting/boarding and backend migrations on the configured Supabase environment.
5. Keep the temporary detailed GPS diagnostics development-only and plan their removal or explicit gating before release.

## 10. Working rules for the next AI

- Start with `git status --short`, `git diff`, `git diff --cached`, and a list of untracked files. Treat staged and unstaged portions separately; `MM` means both have changes. Do not discard or silently fold unrelated changes away.
- Read the implementation and local migration context before editing. Avoid repeating full audits when a focused trace is enough.
- Make the smallest task-scoped change. Do not change GPS intervals, filter thresholds/algorithms, animation duration, Supabase behavior, UI, or tests unless the user authorizes that scope.
- After edits use `:app:compileDebugKotlin` and then `:app:testDebugUnitTest`. Do not invoke `:app:assembleDebug` or create an APK without the user's separate request.
- The known single `LocationStabilizerTest` failure is baseline context; report it accurately and do not mask/fix it when unrelated.
- Do not put local secrets, exact GPS test tracks, `.local.properties`, or generated IDE/Gradle/Kotlin state into commits. Preserve personal/untracked project work and make an explicit, reviewed inclusion list before staging.
- Check the actual target repository and branch before pushing. In this checkout `origin` may be `MVPProject` rather than `Safar`.
- Do not describe a device/runtime test as passed unless it was actually run on a device; compilation and unit tests are separate evidence.
