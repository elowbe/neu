package com.loom.graph.render;

import com.loom.graph.render.Model3d.Vec;
import com.loom.graph.render.Model3dRenderer.Settings;

/** Y-up orbit about the normalized model origin. Positive drag moves the near face with the cursor. */
record Model3dCamera(Vec right, Vec up, Vec view) {
    static final double ELEVATION = Math.toRadians(20);
    static final double LIMIT = Math.toRadians(89.9);

    // Keep the configured view in its original half-turn, including inputs
    // outside [-pi/2, pi/2]. A small drag must never jump to a different pole.
    static double dragPitch(double rotationX, double delta) {
        double pitch = ELEVATION + rotationX;
        double center = Math.rint(pitch / Math.PI) * Math.PI;
        return Math.clamp(pitch + delta, center - LIMIT, center + LIMIT) - ELEVATION;
    }

    static double distance(double radius) { return radius * 3.6; }

    static Model3dCamera from(Settings settings) {
        double pitch = ELEVATION + settings.rotationX(), yaw = settings.rotationY();
        double c = Math.cos(yaw), s = Math.sin(yaw), h = Math.cos(pitch);
        Vec right = new Vec(c, 0, s);
        Vec view = new Vec(-s * h, Math.sin(pitch), c * h);
        return new Model3dCamera(right, view.cross(right), view);
    }

    // Fit a bounding sphere with a margin even in portrait viewports. Zoom changes
    // focal length, so inspecting a detail never pushes the eye through the mesh.
    float[] perspective(Settings settings, double radius) {
        double distance = distance(radius);
        double focal = .9 * Math.sqrt(distance * distance - radius * radius) / radius * settings.zoom();
        double size = Math.min(settings.width(), settings.height());
        Vec x = right.mul(focal * size / settings.width()), y = up.mul(focal * size / settings.height());
        double near = .05 * radius, far = 10 * radius;
        double a = (far + near) / (far - near);
        Vec z = view.mul(-a);
        return new float[]{
            (float)x.x(), (float)y.x(), (float)z.x(), (float)-view.x(),
            (float)x.y(), (float)y.y(), (float)z.y(), (float)-view.y(),
            (float)x.z(), (float)y.z(), (float)z.z(), (float)-view.z(),
            0, 0, (float)(distance * a - 2 * far * near / (far - near)), (float)distance
        };
    }
}
