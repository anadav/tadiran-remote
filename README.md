# Tadiran Remote

A simple Android remote for **Tadiran** air conditioners (TAC 297 remote), for phones with a
built-in IR blaster.

<p>
  <img src="screenshots/cool.png" width="240" alt="Cool mode">
  <img src="screenshots/heat_dark.png" width="240" alt="Heat mode, dark theme">
  <img src="screenshots/off.png" width="240" alt="Off">
</p>

An AC remote sends its whole state (power, mode, fan speed and temperature) in every
button press. The app does the same. It keeps track of the state you've chosen, and each
change sends a message describing it. Several quick +/− taps send only the temperature you
end on.

- **Power** sends Off, or the current state when turning on. **Resend** (↻, or long-press on
  power) sends the current state again, for example after someone used the original remote.
- **Modes:** Cool, Heat, Dry, Fan, Auto. Temperatures 16–30 °C. Fan speeds Low, Mid, High,
  Auto. In Dry mode the fan selector is disabled, and Fan mode has no Auto speed, because
  the real remote behaves that way.
- **Swing** and **Turbo** are *experimental*. Their bits come from other Tadiran and Amcor
  projects. On the TAC 297 unit they were tested on, the AC accepted them (it beeped), but
  they had no visible effect. Turbo has since been changed to match the original Amcor
  codes, which also set the temperature to 12° or 32°; that version is untested.
- **Timer:** pick the time at which the AC should turn off, or on if it is off now, up to 24
  hours ahead. This sets the AC's own timer (השהיה), so the phone isn't needed after that.
  The AC counts in 10-minute steps, so it can switch up to 5 minutes early or late, and the
  shortest time is 10 minutes, also when you change a setting shortly before. Turning the
  AC on or off in the app cancels the timer; the original remote may leave it running. For a
  while after a timer is cancelled, the app repeats the cancellation with every change, in
  case the AC missed it, so the AC beeps more.
- **Listening** (microphone icon, off by default): after sending, the app listens for the
  AC console's beeps, and sends once more if it hears none. If there is still no beep, it
  offers to send again, which is always safe: each message holds all the settings. The sound is analysed on the
  phone and not stored. It expects the TAC 297 console's reply, two short 4 kHz beeps.
- **Lab** (flask icon) sends the current state with chosen bits flipped, to find out what
  the undecoded bits do. This is how the AC's timer was found.

## Install

Download the APK from the [latest release](../../releases/latest) on the phone and open it.
You'll need to allow installing apps from your browser.

## Protocol

The app builds each IR message itself instead of replaying recordings. The format is
IRremoteESP8266's
[Amcor](https://github.com/crankyoldgit/IRremoteESP8266/blob/master/src/ir_Amcor.h)
protocol: 8 bytes sent LSB-first, where a long mark is a 1. The full layout is in
[`TadiranProtocol.kt`](app/src/main/java/zone/amit/tadiranremote/TadiranProtocol.kt).

The timer (השהיה) sets the power value to 2 and puts the time left in byte 4, in 10-minute
units. It means "switch at that time": an AC that is on turns off, and one that is off turns
on. Zero time clears the timer. It was found by probing a real unit, following a comment in
[tadiran-ac-esphome](https://github.com/amirlanesman/tadiran-ac-esphome). Byte 3 is zero in
every known capture.

The unit tests check the encoder against SmartIR's recordings of the real remote
(`app/src/test/resources/smartir_1345.ir`, from
[tadiran-irdb](https://github.com/anadav/tadiran-irdb)). 295 of the 301 match byte for byte
(the swing bits are taken from the recording, because its name doesn't include them).
The other 6 are broken in SmartIR and are fixed by encoding:

- Cool/Auto/17, Auto/Auto/20 and Fan/Mid/23 are bit-shifted, so the checksum is wrong.
- Cool/High/17 and 18 are swapped, and Cool/High/28 sends 29°.

## Building

You need JDK 21 and an Android SDK with `platforms;android-37.2`.

```sh
./gradlew testDebugUnitTest assembleDebug          # unit tests + debug APK
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew recordRoborazziDebug                     # re-render screenshots/
```

Pushing a `v*` tag makes CI build a signed release APK and attach it to a GitHub release.
Signing uses the `SIGNING_*` repository secrets. Local release builds read
`SIGNING_KEYSTORE` (a path to the keystore), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`
and `SIGNING_KEY_PASSWORD` from the environment, and use the debug key if it isn't set.

## License

MIT. See [LICENSE](LICENSE).
