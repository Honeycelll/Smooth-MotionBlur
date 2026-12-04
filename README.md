# Smooth Motion Blur (Fabric, Minecraft 1.21.11)

Client-side motion blur by frame accumulation, plus a blurred world behind open GUIs.

- Press **M** (rebindable in Controls) for the settings screen
- `/motionblur <0-100>`, `/motionblur toggle`, `/motionblur gui`
- Settings are saved to `config/smoothmotionblur.json`

## Build
1. Install JDK 21.
2. Install Gradle 9.2.1 once and run `gradle wrapper` in this folder (creates `gradlew` and the wrapper jar), or just run `gradle build`.
3. `./gradlew build` -> the jar is in `build/libs/smoothmotionblur-1.0.0.jar` (not the `-sources` jar).
4. Copy it into `.minecraft/mods/` together with Fabric API.
