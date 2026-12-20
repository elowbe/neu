package com.loom.graph.nodes;

import java.util.List;
import com.loom.graph.Attribute;
import com.loom.graph.BaseUINode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.jinteractive.gui.neo.NeoTableDisplay;
import com.jinteractive.gui.neo.NeoTableDisplay.Column;

public class UiTableNode extends BaseUINode {
    {
        nodeDescription = "Creates a table from a Java List of data rows and a List of NeoTableDisplay column definitions, with configurable dimensions and shared UI value handling.";
    }


    public UiTableNode(Graph graph) {
        super(graph, true);
        addAttribute(new Attribute(this, List.class, "data", IOState.INPUT, false));
        addAttribute(new Attribute(this, List.class, "columns", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "width", IOState.INPUT, false));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.INPUT, false));
    }

    @SuppressWarnings("unchecked")
    @Override
    public void execute() {
        List<Object> data = getAttribute("data").getValue() instanceof List ? 
            (List<Object>) getAttribute("data").getValue() : null;
        List<Column<Object>> columns = getAttribute("columns").getValue() instanceof List ? 
            (List<Column<Object>>) getAttribute("columns").getValue() : null;
        
        if (data == null || columns == null) {
            return;
        }

        NeoTableDisplay<Object> table = new NeoTableDisplay<>(getCamera(), getFont());
		getGraph().createdDisplays.add(table);

        // Set dimensions if provided
        Integer width = getAttribute("width").getValue() instanceof Integer ? 
            (Integer) getAttribute("width").getValue() : 800;
        Integer height = getAttribute("height").getValue() instanceof Integer ? 
            (Integer) getAttribute("height").getValue() : 600;
        
        table.bounds.size.x = width;
        table.bounds.size.y = height;

        // Add columns
        for (Column<Object> column : columns) {
            table.addColumn(column);
        }

        // Set data
        table.setData(data);

        setUIOutput(table);
        super.execute();
    }
}