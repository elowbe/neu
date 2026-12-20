// Sample one closed centreline. Use these same segments for distance, lap gates and off-road tests.
def centre(double a) {
    [track.radiusX*(1d-Math.cos(a))+track.bend*(1d-Math.cos(3d*a)), -track.radiusZ*Math.sin(a)]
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
        for (double s : [-track.halfWidth,track.halfWidth]) v.addAll([q[0]-s*dz/len,0d,q[1]+s*dx/len,s,metres])
        int k=2*i
        if (i<n) ix.addAll([k,k+1,k+2, k+2,k+1,k+3])
        p=q
    }
    [v,ix]
}
