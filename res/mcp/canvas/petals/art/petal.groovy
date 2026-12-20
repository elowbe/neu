import java.awt.*

Texture create(Gpu gpu) {
    return gpu.art(96,112){ g ->
        def p=new java.awt.geom.Path2D.Double()
        p.moveTo(48,108)
        p.curveTo(2,80,0,4,36,6)
        p.lineTo(48,20)
        p.lineTo(60,6)
        p.curveTo(96,4,94,80,48,108)
        g.paint=new GradientPaint(0f,6f,Color.WHITE,0f,108f,Color.PINK)
        g.fill(p)
    }
}
