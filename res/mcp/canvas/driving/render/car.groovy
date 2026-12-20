// Build fixed transforms once. Only steering and the whole car's pose vary each frame.
@Field def parts = []
@Field Mesh tyre

void setup(Gpu gpu, loft) {
    parts.clear()
    parts << [loft.loft(gpu, model.shell.rings, model.shell.power), Mat4.identity(), model.paint]
    parts << [loft.loft(gpu, model.glass.rings, model.glass.power), Mat4.identity(), model.tint]
    tyre = loft.loft(gpu, model.tyre.rings, model.tyre.power)
    for (p in model.parts.values()) {
        def mesh = p.mesh == 'sphere' ? gpu.sphere() : gpu.cube()
        def color = p.color instanceof String ? model[p.color] : (p.color ?: model.trim)
        def step = p.step ?: [0,0,0]
        for (int side : (p.mirror ? [-1,1] : [1])) {
            for (int i=0; i<(p.count ?: 1); i++) {
                def pose = Mat4.translation(side*(p.at[0]+i*step[0]), p.at[1]+i*step[1], p.at[2]+i*step[2])
                parts << [mesh, pose.rotateX(p.pitch ?: 0).scale(*p.size), color]
            }
        }
    }
}

void draw(Gpu gpu, Mat4 view, Mat4 car, double steer) {
    for (p in parts) gpu.lit(p[0], view, car*p[1], p[2])
    def w = model.wheels
    for (int side : [-1,1]) {
        for (double axle : w.axles) {
            def yaw = Math.PI/2d - (axle < 0d ? w.steerAngle*steer : 0d)
            def wheel = car * Mat4.translation(w.x*side,w.y,axle).rotateY(yaw)
            gpu.lit(tyre, view, wheel, model.trim)
            gpu.lit(gpu.sphere(), view, wheel.translate(0,0,w.rimOffset*side).scale(*w.rimSize), w.rimColor)
        }
    }
}
