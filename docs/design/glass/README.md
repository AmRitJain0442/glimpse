# Glass UI

Renders from the JVM screenshot tests (Robolectric native graphics + Roborazzi), at half
resolution. Regenerate with:

```
./gradlew :app:testDebugUnitTest --tests "ai.glimpse.screenshots.*"
```

Full-size images land in `app/build/outputs/roborazzi/`. The contrast table comes from
`GlassContrastTest` and is written to `app/build/reports/glass-contrast.md`.

| File | What it shows |
|---|---|
| `before-after-setup-dark.png` | Setup, dark: before (left) and after |
| `before-after-settings-dark.png` | Settings, dark: before and after |
| `before-after-status-light.png` | Status, light: before and after |
| `glass-gallery.png` | Setup dark, Settings light, Status dark |
| `solid-surfaces-and-api30.png` | Solid surfaces (dark, light) and the Android 11 no-blur fallback |
| `component-states.png` | Loading, error chip, notes, fields, slider, switches, disabled buttons (dark, light) |
| `live-view.png` | The Live View camera screen |
