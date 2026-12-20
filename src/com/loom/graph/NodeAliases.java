package com.loom.graph;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Other words people search for when they want this node, e.g. "multiply",
 * "times" and "*" for MultiplicationNode. Node search (Neu's spotlight, the
 * agent's node catalog) matches them like the node's name.
 * <p>
 * Read from the class without creating the node ({@link Node#aliasesOf}), so
 * searching stays cheap. Not inherited: a subclass is a different node and
 * names its own aliases.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface NodeAliases {
	String[] value();
}
