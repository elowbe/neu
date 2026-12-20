package com.jinteractive.main;

public class Console {
	public static enum FilterLevel {
		VERBOSE, DEBUG, PRODUCTION
	};
 
	public static FilterLevel filterLevel = FilterLevel.DEBUG;
	
	public static void log(int importance, Object out) {
		if (filterLevel == FilterLevel.VERBOSE && importance >= 0) {
			System.out.println(out);
		} else if (filterLevel == FilterLevel.DEBUG && importance >= 3) {
			System.out.println(out);
		} else if (filterLevel == FilterLevel.PRODUCTION && importance >= 6) {
			System.out.println(out);
		} 

	}

	public static void err(int importance, Object out) {
		if (filterLevel == FilterLevel.VERBOSE && importance >= 0) {
			System.err.println(out);
		} else if (filterLevel == FilterLevel.DEBUG && importance >= 3) {
			System.err.println(out);
		} else if (filterLevel == FilterLevel.PRODUCTION && importance >= 6) {
			System.err.println(out);
		}
	}

	public static void log(Object out) {
		log(3, out);
	}

}
