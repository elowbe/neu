# Game input

Run [controllers.neu](examples/controllers.neu) to check a device in the editor. Click the canvas if it lacks focus. Try A/D to turn, W for throttle, Space for brake and C for clutch. The upper meters combine inputs from all devices. The lower meters show unfiltered readings for one controller. Use **[** and **]** or the shoulder buttons to select it, and **Tab** to page through groups of eight axes. V or the first player's west button tests a brief vibration on slot 1.

Neu uses the desktop's [SDL3 gamepad mappings](https://wiki.libsdl.org/SDL3/CategoryGamepad) and [joystick interface](https://wiki.libsdl.org/SDL3/CategoryJoystick). Both ship in exported apps. Availability depends on the OS, driver, device mode and permissions. If a controller has no standard mapping, use the raw axes, buttons and hats. A device the OS and SDL cannot see needs driver or connection troubleshooting first. Keyboard input continues to work if the controller backend fails. Check the `error` terminal or `input.error`.

## Using nodes

Find these nodes in **Input**. Connect **UiCanvas → ui** to **canvas** to follow one focused canvas, including its simulated playtests. Leave the input free to read from the panel. Keyboard events are local to Neu or the exported window. A console graph without a window can poll hardware controllers.

| Node | What to wire |
| --- | --- |
| KeyboardInput | Set `key` to SPACE, W, LEFT or another Java KeyEvent name. Set `negativeKey` to A and `key` to D for a signed axis. |
| ControllerInput | Choose a `slot` and set `control` to a named or raw control below. |
| InputAction | Set `binding` to `key:SPACE\|south`. Connect `pressed` to a branch's `enabled` for a single action, or use `down` for a held action. |
| InputVector | Bind `horizontal` and `vertical` for movement. Read `x`, `y` and `length`. A radial dead zone filters drift and the maximum length is 1. |
| WheelInput | Read `steering`, `throttle`, `brake` and `clutch` together. Select a separate `pedalSlot` or leave it at 0 to follow `slot`. |
| InputDevices | Read `count`, `controllers` and the selected device's metadata, axes, held buttons, hat directions and feedback capabilities. Slot 0 follows the last active controller and falls back to the first connected device. |
| ControllerRumble | Connect InputDevices' `device` and a Boolean `trigger`. Each rising edge requests vibration with `low` and `high` motor strengths from 0 to 1 for up to 5000 ms. Check `sent` for support. |
| WheelFeedback | Set a positive wheel `slot`. Use `engage` to keep feedback active while driving. Set a low `gain`, then supply signed torque, a centering spring or damping. Select `trueForce` for a compatible Logitech interface. |

Input nodes update while the graph runs. Set `live` to false for a single snapshot. The `value` output is numeric. The `down` output checks its magnitude against `threshold` (default 0.5). The `pressed` and `released` outputs pulse on transitions. A short tap can produce both in the same update. Use `pressCount` to track successive presses. For frame-by-frame game logic read the canvas directly.

## Binding controls

Separate alternatives with `|`, and prefix a control with `-` to invert it. For example, `-key:A|key:D|-dpadLeft|dpadRight|leftX|steering` accepts keys, the D-pad, a stick and a wheel. The strongest positive and negative inputs are added, so two right inputs stay at full speed and equal opposing inputs cancel. Change bindings by editing the input or connecting a text value.

| Controls | Values |
| --- | --- |
| `key:SPACE`, `key:VK_SHIFT`, `key:LEFT` | 0 or 1. Key repeat does not create additional presses. |
| `south`, `east`, `west`, `north` | Physical face positions. Aliases include A/B/X/Y and cross/circle/square/triangle. Printed labels vary. |
| `dpadUp`, `dpadRight`, `dpadDown`, `dpadLeft`, `lb`, `rb`, `ls`, `rs`, `start`, `back`, `guide` | 0 or 1. Additional mapped buttons include touchpad, leftPaddle1/2, rightPaddle1/2 and misc1 through misc6. |
| `leftX`, `leftY`, `rightX`, `rightY`, `steering` | −1 to 1. Right and down are positive. |
| `lt`, `rt`, `throttle`, `brake`, `clutch` | 0 released to 1 fully pressed. |
| `axis0`, `button0`, `hat0up`, `hat0right`, `hat0down`, `hat0left` | Raw indices start at 0. Axes span −1 to 1. A diagonal hat activates two directions. |

Set `deadzone` to 0 for the full range, or a number below 1 to filter small movements. The remaining travel scales to full strength. The default −1 selects 0.15 for sticks, 0.02 for steering, triggers and pedals, and 0 for raw axes. An absent device or control reads as zero, including a calibrated pedal.

## Wheels and pedals

Start with the pedals released. Neu recognizes SDL wheels and common Logitech devices including G25, G27, G29, G920, G923, PRO and RS50. The [SDL LG4FF layout](https://github.com/libsdl-org/SDL/blob/release-3.4.x/src/joystick/hidapi/SDL_hidapi_lg4ff.c) uses steering, clutch, throttle and brake in that order for G25/G27/G29. Other wheel profiles start with steering, throttle, brake and clutch. Two-axis wheels default to a shared pedal axis. A separate device named as pedals starts with throttle, brake and clutch. These are starting layouts. OS drivers, compatibility modes and adapters can change the order or polarity. Rumble, steering torque and TRUEFORCE have separate capability checks.

1. Open the monitor, select the device and move one control at a time. Note the axis number and both endpoints. If an axis initially shows zero, cycle the pedal and return it to rest.
2. Set the corresponding WheelInput binding to `axisN[rest,full]`. For instance, use `axis2[1,-1]` if raw axis 2 goes from +1 to −1, or `axis2[-0.9,0.8]` for limited travel. Use `-axis0` to reverse steering.
3. To split a shared axis around zero, use `axis1[0,-1]` for throttle and `axis1[0,1]` for brake. For a separate USB pedal unit select its slot with `pedalSlot`. Test rest, partial travel and full travel before driving.
4. Save the graph to keep the bindings. Recheck slots after reconnecting devices.

## Steering force and Logitech TRUEFORCE

**Wheel feedback starts off.** Secure the wheel and keep the rim clear during setup. In [controllers.neu](examples/controllers.neu), select the wheel with the bracket keys. Press **F** for gentle centering or **T** for experimental TRUEFORCE. Feedback stays on until you press the same key again, switch wheels or leave the canvas. Press the other mode key to switch modes if supported. The monitor shows the active mode or driver error. The driving reference uses the same keys for slot 1, with speed-dependent centering and texture. Begin at low gain. Stop if the force pushes away from center and check your steering direction and `invert` setting.

- **SDL steering** uses the selected joystick's [steering axis](https://wiki.libsdl.org/SDL3/SDL_HAPTIC_STEERING_AXIS) and requires a driver with a constant-force effect. Neu checks constant-force support when you engage it.
- **G920 on macOS** uses [HID++ force feedback](https://github.com/torvalds/linux/blob/master/drivers/hid/hid-logitech-hidpp.c) over USB when SDL reports no haptic device. Connect one G920 (`046d:c262`). Check `canForceFeedback`, leave `trueForce` off and press **F** in the controller example. The active mode reads `g920`. For onboard centering, use a pure spring with zero torque and damping and leave invert off. The controller example uses `[spring:1.0, gain:0.16]`. Mixed effects use software steering torque. This path does not require G HUB. It plays one short, renewable effect at a time and preserves the rotation range and global gain.
- **Experimental TRUEFORCE** sends steering and a separate 4 kHz target texture stream over USB. This independent implementation follows the [documented Logitech interface protocol](https://github.com/mescon/logitech-trueforce-linux-driver/blob/master/docs/TRUEFORCE_PROTOCOL.md). It targets USB vendor `046d` with G923 (`c266`, `c26e`), PRO (`c268`, `c272`) or RS50 (`c276`) in PC mode. It requires a matching vendor interface and a successful handshake. It leaves the steering range unchanged. Timing depends on the host, and physical hardware verification is still pending.

Check `canTrueForce` on **InputDevices** for a matching USB interface. Use only one writer per wheel. If detection fails, check PC mode, USB permissions and driver support. Close other feedback apps before testing. Identical devices with ambiguous serial numbers are skipped. A failed TRUEFORCE request leaves the motor off. Turn feedback off, check the error, then select standard steering if available.

For a graph, set **WheelFeedback** → **engage** from a persistent Boolean such as `feedbackEnabled && driving`. Keep it true throughout active driving and false when paused or in menus. Use `live=true`, `slot=1`, `spring=0.3`, `damper=0.1` and `gain=0.08`. Connect **UiCanvas** → **ui** to **WheelFeedback** → **canvas**. `accepted` indicates that Neu accepted a request. Read `mode` and `status` to see the driver result. After a wheel change or focus loss, switch `engage` off and back on to resume.

For a canvas, submit one request per wheel each `tick`. In this example the game sets `globals['driving']` during active play. The player's settings supply `feedbackEnabled` and `useTrueForce`.

```groovy
void tick(Float delta) {
    def wheel = input.controller(1)
    def feedback = globals['driving'] && globals['feedbackEnabled']
    def useTrueForce = globals['useTrueForce']
    if (feedback && useTrueForce && wheel.canTrueForce()) {
        input.wheelFeedback(1, [trueForce:true, spring:0.3, damper:0.1, gain:0.08,
                                frequency:80, vibration:0.3, road:0.1])
    } else if (feedback && !useTrueForce && wheel.canForceFeedback()) {
        input.wheelFeedback(1, [torque:0.0, spring:0.3, damper:0.1, gain:0.08])
    } else {
        input.stopWheelFeedback(1)
    }
    globals['wheel'] = [mode:wheel.feedbackMode(), error:wheel.feedbackError()]
}
```

| Setting | Meaning |
| --- | --- |
| `torque` | Signed steering force from −1 to 1. Use `invert=true` for reversed motor direction. |
| `spring`, `damper` | Strengths from 0 to 1. The spring pulls toward center. Damping resists wheel movement. |
| `gain` | Scales output, default 0.15 and capped at 0.5. A zero gain stops feedback. |
| `trueForce` | Selects the Logitech stream. Defaults to false for standard steering. |
| `frequency`, `vibration`, `road` | TRUEFORCE engine tone in Hz (0–500), tone strength and road noise strength (both 0–1). |

Stop output when pausing or showing menus. Requests expire after 120 ms without renewal. Losing focus, closing a reader, disconnecting or entering a canvas playtest cancels its requests. A forced process kill or USB failure can prevent delivery of a stop command. Follow the wheel manufacturer's shutdown instructions if force persists.

## Canvas scripts and multiple players

Read `input` inside `tick`. Pass it explicitly to helper scripts. The same immutable frame is available in `draw` and `render`. Existing `keysDown`, `buttonsDown`, key and mouse callbacks continue to work.

```groovy
@Field double x = 0, y = 0
void tick(Float delta) {
    def move = input.vector('-key:A|key:D|leftX', '-key:W|key:S|leftY', 1)
    x += move.x * 240 * delta
    y += move.y * 240 * delta
    if (input.pressed('key:R|start', 1)) { x = 0; y = 0 }
    if (input.pressed('south', 2)) input.controller(2).rumble(0.2, 0.5, 100)
}
```

Controller slots start at 1 and remain fixed while connected. A disconnected slot can be reused. Use `input.controllers` to enumerate devices and `input.connected(2)` to check a specific player. Omit the slot or use 0 to combine controllers. Explicit keyboard bindings apply even when a slot is selected, so give different players different keys. To change prompts use `input.activeDevice` and `input.activeSlot` (0 for keyboard). Keep all bindings live so changing devices takes effect immediately.

Use `input.axis('leftX', 1, 0.1)` to override the dead zone. For custom thresholds, `input.signal('rt', 1, 0.02, 0.7)` returns `value`, `down`, `pressed`, `released` and the number of presses this frame in `pressCount`. Each reader gets independent transitions. Losing focus clears held input and preserves connected players' slots.

## Agent playtests

Run with `keep_running=true`, find the canvas ref with `ui_snapshot`, and call `ui_playtest`. These steps test a wheel, then a switch to keyboard, then release.

```json
[
  {"keys":[],"controllers":[{"slot":1,"type":"wheel","axes":{"steering":-0.5,"throttle":0.7}}],"ms":500},
  {"keys":["w","right"],"controllers":[],"ms":300},
  {"keys":[],"ms":200}
]
```

When any step supplies controllers, each step defines the entire virtual set for that canvas. Omit a device to disconnect it. These values are simulated before dead zones and after hardware mapping. Physical input resumes at the end. Use `globals['playtest']` in tick to report movement or other state. Virtual devices cannot verify physical drivers, motor feedback or pedal calibration.
