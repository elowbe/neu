package com.loom.graph.nodes;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * Node that outputs the current date and time in ISO8601 format.
 * Supports UTC or a specified timezone.
 */
public class ISO8601DateNode extends Node {
    {
        nodeDescription = "Outputs the current instant as UTC ISO 8601 text and, when supplied, an offset-formatted timestamp in the requested IANA timezone; invalid timezone input falls back to UTC.";
    }


    public ISO8601DateNode(Graph graph) {
        super(graph);
        
        // Inputs
        addAttribute(new Attribute(this, String.class, "timezone", IOState.INPUT, false));
        
        // Outputs
        addAttribute(new Attribute(this, String.class, "iso8601", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "iso8601Utc", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        try {
            // Get timezone input (optional)
            Object timezoneObj = getAttribute("timezone").getValue();
            String timezone = timezoneObj != null ? timezoneObj.toString().trim() : null;
            
            // Get current time
            Instant now = Instant.now();
            
            // Output UTC ISO8601 format (always available)
            String utcIso8601 = now.toString(); // Instant.toString() returns ISO8601 format
            getAttribute("iso8601Utc").setValue(utcIso8601);
            
            // Output in specified timezone or UTC if no timezone specified
            if (timezone != null && !timezone.isEmpty()) {
                try {
                    ZoneId zoneId = ZoneId.of(timezone);
                    ZonedDateTime zonedDateTime = now.atZone(zoneId);
                    String iso8601 = zonedDateTime.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
                    getAttribute("iso8601").setValue(iso8601);
                } catch (Exception e) {
                    // Invalid timezone, fall back to UTC
                    getAttribute("iso8601").setValue(utcIso8601);
                }
            } else {
                // No timezone specified, use UTC
                getAttribute("iso8601").setValue(utcIso8601);
            }
            
        } catch (Exception e) {
            setError("Failed to get ISO8601 date: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private void setError(String message) {
        getAttribute("iso8601").setValue("ERROR: " + message);
        getAttribute("iso8601Utc").setValue("ERROR: " + message);
    }
}

