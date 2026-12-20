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
