package com.loom.graph.nodes;

import com.loom.graph.*;
import com.loom.splat.GaussianSplatDisplay;

/** GPU Gaussian splat viewer with orbit, zoom, a radial culling slider and UI SetValue support. */
public class UiGaussianSplatNode extends BaseUINode {
    {
        nodeDescription = "Creates an interactive PLY Gaussian-splat viewer with size, splat limits, culling, and axis-flip controls; publishes loading/backend information, splat counts, view state, and errors.";
    }

    public UiGaussianSplatNode(Graph graph) {
        super(graph,false);
        input("ply-path",String.class,"");
        input("width",Number.class,800);input("height",Number.class,600);
        input("max-splats",Number.class,2000000);
        input("cull-radius",Number.class,1.0);
        input("flip-x",Boolean.class,false);input("flip-y",Boolean.class,false);input("flip-z",Boolean.class,false);
        output("loaded",Boolean.class);output("error",String.class);output("render-backend",String.class);
        output("splat-count",Number.class);output("value",String.class);
        output("rotation-x",Number.class);output("rotation-y",Number.class);
        output("cull-radius-value",Number.class);output("visible-splat-count",Number.class);
        output("flip-x-value",Boolean.class);output("flip-y-value",Boolean.class);output("flip-z-value",Boolean.class);
    }
    private void input(String name,Class<?> type,Object value) {addAttribute(new Attribute(this,type,name,IOState.INPUT,false));setAttributeValue(name,value);}
    private void output(String name,Class<?> type) {addAttribute(new Attribute(this,type,name,IOState.OUTPUT,false));}
    private int integer(String name,int min,int max) {
        Number n=getAttributeValueAs(name,Number.class);
        if(n==null||!Double.isFinite(n.doubleValue())||n.doubleValue()!=n.intValue()||n.intValue()<min||n.intValue()>max) throw new IllegalArgumentException(name+" must be an integer from "+min+" to "+max);
        return n.intValue();
    }
    @Override public void execute() {
        setAttributeValue("loaded",false);setAttributeValue("error","");setAttributeValue("render-backend","");
        setAttributeValue("splat-count",0);setAttributeValue("value","");setAttributeValue("rotation-x",0);setAttributeValue("rotation-y",0);
        setAttributeValue("visible-splat-count",0);setAttributeValue("cull-radius-value",1.0);
        setAttributeValue("flip-x-value",false);setAttributeValue("flip-y-value",false);setAttributeValue("flip-z-value",false);
        if(!getGraph().canCreateUI) {setAttributeValue("error","Gaussian viewer requires a UI-enabled graph");return;}
        GaussianSplatDisplay display=null;
        try {
            if(getGraphicsPanel()==null) throw new IllegalStateException("Connect a UI camera or parent");
            display=new GaussianSplatDisplay(getGraphicsPanel(),integer("width",16,4096),integer("height",112,4096),integer("max-splats",1,10000000));
            Number radius=getAttributeValueAs("cull-radius",Number.class);
            display.setCullRadius(radius==null?1:radius.doubleValue());
            display.setFlips(Boolean.TRUE.equals(getAttributeValueAs("flip-x",Boolean.class)),
                    Boolean.TRUE.equals(getAttributeValueAs("flip-y",Boolean.class)),Boolean.TRUE.equals(getAttributeValueAs("flip-z",Boolean.class)));
            setUIOutput(display);super.execute();
            display.setValue(getAttributeValueAs("ply-path",String.class));
            while(getGraph().isRunning&&!display.isDestroyed()) {
                setAttributeValue("loaded",display.isReady());setAttributeValue("error",display.getError());
                setAttributeValue("render-backend",display.getBackend());setAttributeValue("splat-count",display.getSplatCount());
                setAttributeValue("value",display.getValue());
                setAttributeValue("cull-radius-value",display.getCullRadius());
                setAttributeValue("visible-splat-count",display.getVisibleSplatCount());
                boolean[] flips=display.getFlips();setAttributeValue("flip-x-value",flips[0]);
                setAttributeValue("flip-y-value",flips[1]);setAttributeValue("flip-z-value",flips[2]);
                double[] angles=display.getRotation();setAttributeValue("rotation-x",angles[0]);setAttributeValue("rotation-y",angles[1]);
                Thread.sleep(32);
            }
        } catch(InterruptedException e) {Thread.currentThread().interrupt();}
        catch(Exception e) {setAttributeValue("error",e.getMessage()==null?e.toString():e.getMessage());}
        finally {if(display!=null) display.destroy();setAttributeValue("loaded",false);}
    }
}
