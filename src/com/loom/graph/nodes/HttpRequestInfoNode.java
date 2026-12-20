package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.ArrayList;
@Deprecated
public class HttpRequestInfoNode extends Node {
    {
        nodeDescription = "Legacy holder for an externally supplied request IP address. execute does nothing; setInfo updates the ip-address output.";
    }

	public HttpRequestInfoNode(Graph graph) {
		super(graph);
		addAttribute(new Attribute(this, String.class, "ip-address", IOState.OUTPUT, false));
	}

	public void execute() {

	}
	
	public void setInfo(String ip) {
		getAttribute("ip-address").setValue(ip);
	}

}