import com.neoloom.runtime.Res
@Field def parts = []
void setup(Gpu gpu){
    gpu.pipelinedReadback = true
    gpu.resolutionScale=1.5d
    gpu.clearColor=[0.22,0.17,0.34]
    for (p in Res.json('res/canvas/scene/models/bear.json').parts) {
        for (int side : (p.mirror ? [-1,1] : [1])) {
            def pose=Mat4.translation(side*p.at[0],p.at[1],p.at[2]).scale(*p.size)
            parts << [pose, p.color]
        }
    }
}
void render(Gpu gpu){
    def view=Mat4.lookAt(0,1.4,4,0,0,0,0,1,0)
    def root=Mat4.identity().rotateY(0.65d*Math.sin(gpu.time))
    gpu.lit(gpu.plane(),view,Mat4.translation(0,-0.72,0).scale(60),[0.36,0.32,0.56])
    // Nested flat discs approximate a soft contact shadow.
    for(int i=0;i<8;i++){
        double d=1.72d-i*0.13d, v=0.34d-i*0.026d
        gpu.lit(gpu.sphere(),view,Mat4.translation(0.1,-0.719+i*0.001,0).scale(d,0.005,d),[v,v*0.88d,v*1.55d])
    }
    for (p in parts) gpu.lit(gpu.sphere(48), view, root*p[0], p[1])
}
