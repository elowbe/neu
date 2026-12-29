import com.neoloom.runtime.Res
// Metres, seconds, +Y up, nose along -Z. Positive heading turns right.
// F toggles centering and T toggles TRUEFORCE on a compatible wheel in slot 1.
// WASD/arrows, left stick + triggers, or wheel + pedals. Space brakes, S/east reverses, R/start resets.
@Field def driver = Res.script('res/canvas/scene/logic/controls.groovy')
@Field def track = Res.json('res/canvas/scene/tracks/club.json')
@Field def course = Res.script('res/canvas/scene/geometry/road.groovy', [track:track])
@Field def vehicle = Res.script('res/canvas/scene/render/car.groovy',
        [model:Res.json('res/canvas/scene/models/car.json')])
@Field Mesh road
@Field Shader asphalt, sky, reflector
@Field Instances posts

void tick(Float delta) { driver.tick(delta, input, globals) }

void setup(Gpu gpu) {
    gpu.pipelinedReadback = true
    if (!(track.samples instanceof Integer) || track.samples < 3 ||
        !(track.postInterval instanceof Integer) || track.postInterval < 1 || track.halfWidth <= 0)
        throw new IllegalArgumentException('Check samples, postInterval and halfWidth in tracks/club.json')
    gpu.resolutionScale=1.4d
    vehicle.setup(gpu, Res.script('res/canvas/scene/geometry/loft.groovy'))
    def data=course.ribbon(track.samples)
    road=gpu.mesh('position:3 lane:2',data[0],data[1])
    def anchors=[]
    for (int k=0;k<track.samples;k+=track.postInterval) {
        for(int j : [0,5]) {
            int i=k*10+j
            anchors.addAll([data[0][i],data[0][i+2]])
        }
    }
    posts=gpu.instances('xz:2',anchors)
    reflector = gpu.shader(Res.text('res/canvas/scene/shaders/reflector.vert'), Res.text('res/canvas/scene/shaders/reflector.frag'))
    sky = gpu.shader(Res.text('res/canvas/scene/shaders/sky.frag'))
    asphalt = gpu.shader(Res.text('res/canvas/scene/shaders/asphalt.vert'), Res.text('res/canvas/scene/shaders/asphalt.frag'))
}

void render(Gpu gpu) {
    double x=driver.x, z=driver.z, cameraYaw=driver.cameraYaw
    double fx=Math.sin(cameraYaw), fz=-Math.cos(cameraYaw)
    def view=Mat4.lookAt(x-fx*6.9d,2.85,z-fz*6.9d, x+fx*4d,.72,z+fz*4d, 0,1,0)
    def car=Mat4.translation(x,0,z).rotateY(-driver.heading)
    gpu.depthTest(false)
    gpu.draw(sky.set('yaw',cameraYaw))
    gpu.depthTest(true)
    gpu.lit(gpu.plane(),view,Mat4.translation(0,-.025,0).scale(900),[.55,.60,.27])
    def vp=gpu.perspective(45,.05,1000)*view
    gpu.draw(asphalt.set('mvp',vp).set('halfWidth',track.halfWidth),road)
    gpu.draw(reflector.set('mvp',vp),gpu.cube(),posts)
    vehicle.draw(gpu, view, car, driver.steer)
}
