import java.awt.event.KeyEvent

@Field double x=0d, z=0d, heading=0d, speed=0d, steer=0d, cameraYaw=0d
void tick(Float delta, keysDown, globals) {
    def down = { a,b -> keysDown.contains(a) || keysDown.contains(b) }
    double turn = (down(KeyEvent.VK_D,KeyEvent.VK_RIGHT)?1:0) - (down(KeyEvent.VK_A,KeyEvent.VK_LEFT)?1:0)
    double pedal = (down(KeyEvent.VK_W,KeyEvent.VK_UP)?1:0) - (down(KeyEvent.VK_S,KeyEvent.VK_DOWN)?1:0)
    boolean brake = keysDown.contains(KeyEvent.VK_SPACE)
    if (keysDown.contains(KeyEvent.VK_R)) {
        x=z=heading=speed=steer=cameraYaw=0d
        pedal=turn=0d
    }
    double remaining = Math.min(0.1d,delta.doubleValue())
    while (remaining > 0d) {
        double dt = Math.min(remaining,1d/120d)
        remaining -= dt
        steer += (turn-steer)*(1d-Math.exp(-10d*dt))
        double drag = 0.65d + 0.004d*speed*speed
        if (brake || pedal==0d || pedal*speed<0d) {
            double decel = (brake || pedal!=0d) ? 15d : drag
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
    globals['playtest'] = "x=$x z=$z heading=$heading speed=$speed steer=$steer"
}
