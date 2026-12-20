package com.loom.graph.nodes;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.json.JSONObject;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.vision.OpenPoseUtil;
import com.loom.vision.OpenPoseUtil.Keypoint;

public class OpenPoseBoneWarpNode extends Node {
    {
        nodeDescription = "Uses parent and child OpenPose skeletons to warp child-image bone regions onto the parent pose, compositing the transformed parts over the parent image.";
    }


	public OpenPoseBoneWarpNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, BufferedImage.class, "parentImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "parentPoseJson", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "childImage", IOState.INPUT, true));
		addAttribute(new Attribute(this, JSONObject.class, "childPoseJson", IOState.INPUT, true));
		addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
		addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
	}

	@Override
	public void execute() {
		BufferedImage parentImage = getAttributeValueAs("parentImage", BufferedImage.class);
		BufferedImage childImage = getAttributeValueAs("childImage", BufferedImage.class);
		JSONObject parentJson = getAttributeValueAs("parentPoseJson", JSONObject.class);
		JSONObject childJson = getAttributeValueAs("childPoseJson", JSONObject.class);

		if (parentImage == null || childImage == null || parentJson == null || childJson == null) {
			setError("Missing required inputs: parentImage, childImage, parentPoseJson, childPoseJson");
			return;
		}

		try {
			List<Keypoint> parentKps = OpenPoseUtil.fromJson(parentJson);
			List<Keypoint> childKps = OpenPoseUtil.fromJson(childJson);

			BufferedImage result = new BufferedImage(parentImage.getWidth(), parentImage.getHeight(),
					BufferedImage.TYPE_INT_ARGB);

			Graphics2D g = result.createGraphics();
			try {
// Draw base parent image first
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				g.setComposite(AlphaComposite.SrcOver);
				g.drawImage(parentImage, 0, 0, null);

// Piecewise bone warp: map child bones to parent bones
				for (int[] pair : POSE_PAIRS_COCO) {
					Keypoint pa = getKeypoint(parentKps, pair[0]);
					Keypoint pb = getKeypoint(parentKps, pair[1]);
					Keypoint ca = getKeypoint(childKps, pair[0]);
					Keypoint cb = getKeypoint(childKps, pair[1]);

					if (!isValid(pa) || !isValid(pb) || !isValid(ca) || !isValid(cb))
						continue;

					Point2D.Double pA = new Point2D.Double(pa.x, pa.y);
					Point2D.Double pB = new Point2D.Double(pb.x, pb.y);
					Point2D.Double cA = new Point2D.Double(ca.x, ca.y);
					Point2D.Double cB = new Point2D.Double(cb.x, cb.y);

					double childLen = pDistance(cA, cB);
					double parentLen = pDistance(pA, pB);
					if (childLen < 1 || parentLen < 1)
						continue;

// Half-widths for bone strips
					double childHalfW = Math.max(4.0, childLen * 0.12);
					double parentHalfW = Math.max(4.0, parentLen * 0.12);

					Point2D.Double[] srcQuad = orientedParallelogram(cA, cB, childHalfW);
					Point2D.Double[] dstQuad = orientedParallelogram(pA, pB, parentHalfW);

// Build affine from 3 points (0,1,2)
					AffineTransform at = computeAffineFrom3Points(srcQuad[0], srcQuad[1], srcQuad[2], dstQuad[0],
							dstQuad[1], dstQuad[2]);
					if (at == null)
						continue;

// Clip to destination quad so only bone region is painted
					Path2D.Double clip = new Path2D.Double();
					clip.moveTo(dstQuad[0].x, dstQuad[0].y);
					clip.lineTo(dstQuad[1].x, dstQuad[1].y);
					clip.lineTo(dstQuad[2].x, dstQuad[2].y);
					clip.lineTo(dstQuad[3].x, dstQuad[3].y);
					clip.closePath();

					java.awt.Shape oldClip = g.getClip();
					g.setClip(clip);
					g.drawImage(childImage, at, null);
					g.setClip(oldClip);
				}
			} finally {
				g.dispose();
			}

			setAttributeValue("outputImage", result);
			setAttributeValue("error", null);
		} catch (Throwable t) {
			setError("Bone warp failed: " + t.getMessage());
		}
	}

	private void setError(String message) {
		setAttributeValue("outputImage", null);
		setAttributeValue("error", message);
	}

	private static boolean isValid(Keypoint kp) {
		return kp != null && kp.x >= 0 && kp.y >= 0 && kp.confidence >= 0.01f;
	}

	private static Keypoint getKeypoint(List<Keypoint> kps, int index) {
		for (Keypoint kp : kps) {
			if (kp.index == index)
				return kp;
		}
		return null;
	}

	private static double pDistance(Point2D a, Point2D b) {
		double dx = a.getX() - b.getX();
		double dy = a.getY() - b.getY();
		return Math.hypot(dx, dy);
	}

	private static Point2D.Double[] orientedParallelogram(Point2D.Double a, Point2D.Double b, double halfWidth) {
		double vx = b.x - a.x;
		double vy = b.y - a.y;
		double len = Math.hypot(vx, vy);
		if (len < 1e-6)
			len = 1e-6;
// Perpendicular unit vector
		double px = -vy / len;
		double py = vx / len;
		double ox = px * halfWidth;
		double oy = py * halfWidth;
		Point2D.Double p0 = new Point2D.Double(a.x - ox, a.y - oy);
		Point2D.Double p1 = new Point2D.Double(a.x + ox, a.y + oy);
		Point2D.Double p2 = new Point2D.Double(b.x + ox, b.y + oy);
		Point2D.Double p3 = new Point2D.Double(b.x - ox, b.y - oy);
		return new Point2D.Double[] { p0, p1, p2, p3 };
	}

	private static AffineTransform computeAffineFrom3Points(Point2D s0, Point2D s1, Point2D s2, Point2D d0, Point2D d1,
			Point2D d2) {
// Solve M * [m00 m01 m02]^T = DX and M * [m10 m11 m12]^T = DY
		double[][] M = new double[][] { { s0.getX(), s0.getY(), 1.0 }, { s1.getX(), s1.getY(), 1.0 },
				{ s2.getX(), s2.getY(), 1.0 } };
		double[] DX = new double[] { d0.getX(), d1.getX(), d2.getX() };
		double[] DY = new double[] { d0.getY(), d1.getY(), d2.getY() };

		double[] mx = solve3x3(M, DX);
		double[] my = solve3x3(M, DY);
		if (mx == null || my == null)
			return null;
		return new AffineTransform(mx[0], my[0], mx[1], my[1], mx[2], my[2]);
	}

	private static double[] solve3x3(double[][] A, double[] b) {
// Gaussian elimination with partial pivoting (3x3)
		double[][] M = new double[3][4];
		for (int i = 0; i < 3; i++) {
			M[i][0] = A[i][0];
			M[i][1] = A[i][1];
			M[i][2] = A[i][2];
			M[i][3] = b[i];
		}

		for (int col = 0; col < 3; col++) {
			int pivot = col;
			for (int r = col + 1; r < 3; r++) {
				if (Math.abs(M[r][col]) > Math.abs(M[pivot][col]))
					pivot = r;
			}
			if (Math.abs(M[pivot][col]) < 1e-9)
				return null;
			if (pivot != col) {
				double[] tmp = M[pivot];
				M[pivot] = M[col];
				M[col] = tmp;
			}
// Normalize pivot row
			double f = M[col][col];
			for (int j = col; j < 4; j++)
				M[col][j] /= f;
// Eliminate other rows
			for (int r = 0; r < 3; r++) {
				if (r == col)
					continue;
				double factor = M[r][col];
				for (int j = col; j < 4; j++)
					M[r][j] -= factor * M[col][j];
			}
		}

		double[] x = new double[] { M[0][3], M[1][3], M[2][3] };
		if (!isFiniteArray(x))
			return null;
		return x;
	}

	private static boolean isFiniteArray(double[] arr) {
		for (double v : arr) {
			if (!Double.isFinite(v))
				return false;
		}
		return true;
	}

// Local copy of COCO pairs to avoid exposing internals
	private static final List<int[]> POSE_PAIRS_COCO = Arrays.asList(new int[] { 1, 2 }, new int[] { 1, 5 },
			new int[] { 2, 3 }, new int[] { 3, 4 }, new int[] { 5, 6 }, new int[] { 6, 7 }, new int[] { 1, 8 },
			new int[] { 8, 9 }, new int[] { 9, 10 }, new int[] { 1, 11 }, new int[] { 11, 12 }, new int[] { 12, 13 },
			new int[] { 1, 0 }, new int[] { 0, 14 }, new int[] { 14, 16 }, new int[] { 0, 15 }, new int[] { 15, 17 });
}





