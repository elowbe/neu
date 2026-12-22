@Field double x=0d, z=0d, heading=0d, speed=0d, steer=0d, cameraYaw=0d
@Field int feedbackWheel = 0
@Field boolean useTrueForce = false
void tick(Float delta, input, globals) {
    double turn = input.axis('-key:A|-key:LEFT|key:D|key:RIGHT|-dpadLeft|dpadRight|leftX|steering')
    double pedal = input.axis('key:W|key:UP|rt|throttle|-key:S|-key:DOWN|-east')
    double brake = input.axis('key:SPACE|lt|brake')
    if (input.pressed('key:R|start')) {
        x=z=heading=speed=steer=cameraYaw=0d
        pedal=turn=0d
    }
    double remaining = Math.min(0.1d,delta.doubleValue())
    while (remaining > 0d) {
        double dt = Math.min(remaining,1d/120d)
        remaining -= dt
        steer += (turn-steer)*(1d-Math.exp(-10d*dt))
        double drag = 0.65d + 0.004d*speed*speed
        if (brake>0d || pedal==0d || pedal*speed<0d) {
            double decel = brake>0d ? drag + (15d-drag)*brake : (pedal!=0d ? 15d : drag)
            speed = Math.copySign(Math.max(0d,Math.abs(speed)-decel*dt),speed)
        } else {
            speed += pedal*((pedal>0d ? 9d : 4d)-drag)*dt
            speed = Math.max(-9d,speed)
        }
        // Bicycle model with a lateral acceleration limit. Reverse naturally changes the yaw sign.
        double curvature = Math.min(0.19d,12d/(speed*speed+1d))*steer
        heading += speed*curvature*dt
        cameraYaw += (heading-cameraYaw)*(1d-Math.exp(-7d*dt))
        x += speed*Math.sin(heading)*dt
        z -= speed*Math.cos(heading)*dt
    }
    def wheel = input.controller(1)
    // Tap a mode key again to stop. A different wheel starts with feedback off.
    boolean center = input.pressed('key:F') && wheel.canForceFeedback()
    boolean texture = input.pressed('key:T') && wheel.canTrueForce()
    if (center || texture) {
        boolean sameMode = feedbackWheel == wheel.id() && useTrueForce == texture
        feedbackWheel = sameMode ? 0 : wheel.id()
        useTrueForce = texture
    }
    if (feedbackWheel == wheel.id() && (useTrueForce ? wheel.canTrueForce() : wheel.canForceFeedback())) {
        double pace = Math.min(1d, Math.abs(speed) / 28d)
        if (!useTrueForce && wheel.feedbackMode() == 'g920') {
            // Let the G920 regulate centering directly from the wheel position.
            input.wheelFeedback(1, [spring: 1d, gain: 0.14d + 0.04d * pace])
        } else {
            input.wheelFeedback(1, [spring: 0.12d + 0.5d * pace, damper: 0.18d, gain: 0.12d,
                trueForce: useTrueForce, frequency: 30d + 150d * pace, vibration: 0.12d + 0.3d * Math.abs(pedal), road: 0.18d * pace])
        }
    } else {
        feedbackWheel = 0
        input.stopWheelFeedback(1)
    }
    globals['playtest'] = "x=$x z=$z heading=$heading speed=$speed steer=$steer device=$input.activeDevice"
}
