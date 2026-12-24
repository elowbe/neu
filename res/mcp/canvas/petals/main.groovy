import com.neoloom.runtime.Res
@Field Texture petal
void setup(Gpu gpu){
    gpu.pipelinedReadback = true
    gpu.clearColor=[0.19,0.12,0.27]
    petal = Res.script('res/canvas/scene/art/petal.groovy').create(gpu)
}
void render(Gpu gpu){
    double t=gpu.time
    def rows=[]
    80.times { i ->
        double a=i*2.4d+t
        double y=(i*73+t*(40+i%27))%(gpu.height+64)-32
        double x=(i*137)%gpu.width+32*Math.sin(a)
        double size=16+i%19
        rows<<[x,y,size*(0.2d+0.6d*Math.abs(Math.cos(a))),size,a,0.88]
    }
    gpu.sprites(petal,rows)
}
