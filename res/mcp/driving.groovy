// Metres, seconds, +Y up, nose along -Z. Positive heading turns right.
// WASD/arrows, left stick + triggers, or wheel + pedals. Space brakes, S/east reverses, R/start resets.
@Field double x=0d, z=0d, heading=0d, speed=0d, steer=0d, cameraYaw=0d
@Field int feedbackWheel = 0
@Field boolean useTrueForce = false
@Field Mesh road, shell, glass, tyre
@Field Shader asphalt, sky, reflector
@Field Instances posts

void tick(Float delta) {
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

// Sample one closed centreline. Use these same segments for distance, lap gates and off-road tests.
def centre(double a) {
    [72d*(1d-Math.cos(a))+8d*(1d-Math.cos(3d*a)), -102d*Math.sin(a)]
}

def ribbon(int n) {
    def v=[], ix=[]
    double metres=0d
    def p=centre(0d)
    for (int i=0;i<=n;i++) {
        double a=2d*Math.PI*i/n
        def q=centre(i==n ? 0d : a), prev=centre(a-0.001d), next=centre(a+0.001d)
        metres += Math.hypot(q[0]-p[0],q[1]-p[1])
        double dx=next[0]-prev[0], dz=next[1]-prev[1], len=Math.hypot(dx,dz)
        for (double s : [-6d,6d]) v.addAll([q[0]-s*dz/len,0d,q[1]+s*dx/len,s,metres])
        int k=2*i
        if (i<n) ix.addAll([k,k+1,k+2, k+2,k+1,k+3])
        p=q
    }
    [v,ix]
}

// Loft rings along local Z. Each row gives z, half-width, centre height, half-height.
// Use the profile slope in the normal for highlights across shoulders and along the roof.
Mesh loft(Gpu gpu, rows, double power=.48d) {
    def v=[], ix=[]
    int n=32
    rows.eachWithIndex { r,i ->
        def a=rows[Math.max(0,i-1)], b=rows[Math.min(rows.size()-1,i+1)]
        for (int j=0;j<n;j++) {
            double u=2d*Math.PI*j/n, c=Math.cos(u), s=Math.sin(u)
            double nx=Math.copySign(Math.pow(Math.abs(c),2d-power),c)/r[1]
            double ny=Math.copySign(Math.pow(Math.abs(s),2d-power),s)/r[3]
            c=Math.copySign(Math.pow(Math.abs(c),power),c)
            s=Math.copySign(Math.pow(Math.abs(s),power),s)
            double nz=-(nx*c*(b[1]-a[1])+ny*(b[2]-a[2]+s*(b[3]-a[3])))/(b[0]-a[0])
            v.addAll([r[1]*c,r[2]+r[3]*s,r[0],nx,ny,nz])
            int k=i*n+j, l=i*n+(j+1)%n
            if (i>0) ix.addAll([k-n,l-n,k, k,l-n,l])
        }
    }
    gpu.mesh('position:3 normal:3',v,ix)
}

void setup(Gpu gpu) {
    gpu.pipelinedReadback = true
    gpu.resolutionScale=1.4d
    def data=ribbon(320)
    road=gpu.mesh('position:3 lane:2',data[0],data[1])
    def anchors=[]
    for (int k=0;k<320;k+=8) {
        for(int j : [0,5]) {
            int i=k*10+j
            anchors.addAll([data[0][i],data[0][i+2]])
        }
    }
    posts=gpu.instances('xz:2',anchors)
    reflector=gpu.shader('''
        layout(location=0) in vec3 p; layout(location=3) in vec2 xz;
        uniform mat4 mvp; out float y;
        void main(){
            y=p.y;
            gl_Position=mvp*vec4(vec3(xz.x,.45,xz.y)+p*vec3(.14,.93,.14),1);
        }''','''
        in float y; out vec4 color;
        void main(){
            color=vec4(abs(y-.24)<.11 ? vec3(.08,.07,.12) : vec3(.98,.93,.87),1);
        }''')
    shell=loft(gpu,[[-2.26,.02,.36,.02],[-2.15,.90,.39,.19],[-1.42,1.01,.46,.33],
        [-.5,.96,.48,.32],[.52,.94,.49,.31],[1.38,1.06,.59,.30],[2.06,1,.546,.28],
        [2.1,.94,.53,.24],[2.11,.01,.53,.01]])
    glass=loft(gpu,[[-1.26,.48,.70,.04],[-.38,.72,.78,.38],[.25,.72,.8,.41],
        [.69,.72,.78,.38],[1.59,.78,.77,.06]],.76d)
    tyre=loft(gpu,[[-.16,.008,0,.008],[-.15,.29,0,.29],[-.12,.345,0,.345],
        [.12,.345,0,.345],[.15,.29,0,.29],[.16,.008,0,.008]],1d)
    sky=gpu.shader('''
        in vec2 uv; out vec4 color; uniform float yaw;
        void main(){
            float a=uv.x*6.+yaw*4.;
            vec3 c=mix(vec3(1.,.80,.59),vec3(.13,.48,.79),smoothstep(.64,1.08,uv.y));
            for(int i=0;i<3;i++){
                float p=a+2.4*float(i);
                float h=.841-.04*float(i)+.04*sin(p)+.025*sin(3.2*p)+.008*sin(9.*p)+.004*sin(24.*p)+.0015*sin(72.*p);
                c=mix(c,vec3(.65,.60,.63)-vec3(.19,.12,.105)*float(i),smoothstep(-.002,.002,h-uv.y));
            }
            color=vec4(c,1.);
        }''')
    asphalt=gpu.shader('''
        layout(location=0) in vec3 position; layout(location=1) in vec2 lane;
        uniform mat4 mvp; out vec2 st;
        void main(){ gl_Position=mvp*vec4(position,1); st=lane; }''','''
        in vec2 st; out vec4 color;
        void main(){
            float x=abs(st.x), w=max(.005,fwidth(x));
            vec3 c=vec3(.19,.21,.26)-.04*exp(-pow(abs(x-2.6),2.));
            float dash=smoothstep(.23,.24,abs(fract(st.y/8.)-.5));
            float stripe=1.-smoothstep(.07-w,.07+w,min(abs(x-5.32),x+dash));
            c=mix(c,vec3(1.,.93,.76),stripe);
            vec3 kerb=mix(vec3(.90,.18,.12),vec3(.97),step(.5,fract(st.y/4.)));
            color=vec4(mix(c,kerb,smoothstep(5.5-w,5.5+w,x)),1.);
        }''')
}

void render(Gpu gpu) {
    double fx=Math.sin(cameraYaw), fz=-Math.cos(cameraYaw)
    def view=Mat4.lookAt(x-fx*6.9d,2.85,z-fz*6.9d, x+fx*4d,.72,z+fz*4d, 0,1,0)
    def car=Mat4.translation(x,0,z).rotateY(-heading)
    gpu.depthTest(false)
    gpu.draw(sky.set('yaw',cameraYaw))
    gpu.depthTest(true)
    gpu.lit(gpu.plane(),view,Mat4.translation(0,-.025,0).scale(900),[.55,.60,.27])
    def vp=gpu.perspective(45,.05,1000)*view
    gpu.draw(asphalt.set('mvp',vp),road)
    gpu.draw(reflector.set('mvp',vp),gpu.cube(),posts)
    def paint=[1,.36,.08], dark=[.05,.065,.095]
    def part={ mesh,m,col -> gpu.lit(mesh,view,car*m,col) }
    part(gpu.sphere(),Mat4.translation(0,.01,0).scale(2.75,.016,5.1),[.035,.04,.06])
    part(shell,Mat4.identity(),paint)
    part(glass,Mat4.identity(),[.065,.16,.24])
    part(gpu.sphere(),Mat4.translation(0,1.15,.28).scale(1.47,.166,1.56),paint)
    for(int j=0;j<4;j++)
        part(gpu.cube(),Mat4.translation(0,1.108-j*0.061,1.10+j*0.13).rotateX(.46).scale(1.23,.027,.075),dark)
    part(gpu.cube(),Mat4.translation(0,.55,2.10).scale(1.79,.215,.05),dark)
    part(gpu.cube(),Mat4.translation(0,.285,2.02).scale(1.80,.115,.28),dark)
    part(gpu.cube(),Mat4.translation(0,1.01,1.94).scale(2.03,.055,.28),dark)
    part(gpu.cube(),Mat4.translation(0,.54,2.135).scale(.35,.125,.012),[1,.87,.51])
    for (int s : [-1,1]) {
        part(gpu.cube(),Mat4.translation(.61*s,.89,1.92).scale(.055,.24,.15),dark)
        part(gpu.cube(),Mat4.translation(.54*s,.593,2.14).scale(.59,.065,.035),[1,.035,.02])
        part(gpu.cube(),Mat4.translation(.54*s,.59,2.16).scale(.55,.022,.015),[1,.68,.47])
        part(gpu.cube(),Mat4.translation(.765*s,.52,2.14).scale(.14,.053,.035),[1,.05,.01])
        part(gpu.sphere(),Mat4.translation(.62*s,.25,2.17).scale(.21,.17,.14),[.56,.60,.63])
        part(gpu.sphere(),Mat4.translation(.62*s,.25,2.20).scale(.164,.132,.14),dark)
        for (int k=0;k<3;k++)
            part(gpu.cube(),Mat4.translation((.08+.17*k)*s,.18,2.14).scale(.032,.147,.13),dark)
        part(gpu.sphere(),Mat4.translation(.98*s,.88,-.54).scale(.30,.13,.20),paint)
        for (double axle : [-1.39d,1.38d]) {
            def wheel=Mat4.translation(.945*s,.35,axle).rotateY(Math.PI/2d-(axle<0d ? .34d*steer : 0d))
            part(tyre,wheel,dark)
            part(gpu.sphere(),wheel.translate(0,0,.16*s).scale(.46,.46,.035),[.69,.73,.79])
        }
    }
}
