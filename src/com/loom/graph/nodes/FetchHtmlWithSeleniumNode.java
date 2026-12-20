package com.loom.graph.nodes;

import java.time.Duration;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.support.ui.WebDriverWait;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class FetchHtmlWithSeleniumNode extends Node {
    {
        nodeDescription = "Loads a URL in headless Chrome, waits up to waitTimeSeconds for document readiness, and returns page-source HTML parsed as a Jsoup Document. Closes the browser afterward.";
    }

    private WebDriver driver;
    
    public FetchHtmlWithSeleniumNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "url", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "waitTimeSeconds", IOState.INPUT, false));
        addAttribute(new Attribute(this, Document.class, "document", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        
        // Set default wait time to 5 seconds if not specified
        getAttribute("waitTimeSeconds").setValue(5);
    }

    @Override
    public void execute() {
        String url = (String) getAttribute("url").getValue();
        Integer waitTimeSeconds = (Integer) getAttribute("waitTimeSeconds").getValue();
        
        try {
            // Initialize Chrome with options
            ChromeOptions options = new ChromeOptions();
            options.addArguments("--headless");  // Run in headless mode
            options.addArguments("--disable-gpu");  // Applicable to windows os only
            options.addArguments("--no-sandbox");  // Bypass OS security model
            options.addArguments("--disable-dev-shm-usage");  // Overcome limited resource problems
            
            driver = new ChromeDriver(options);
            
            // Navigate to the URL
            driver.get(url);
            
            // Wait for the page to load with JavaScript execution
            if (waitTimeSeconds > 0) {
                new WebDriverWait(driver, Duration.ofSeconds(waitTimeSeconds))
                    .until(webDriver -> "complete".equals(
                        ((org.openqa.selenium.JavascriptExecutor) webDriver)
                        .executeScript("return document.readyState")));
            }
            
            // Get the fully rendered HTML
            String pageSource = driver.getPageSource();
            
            // Parse the HTML with Jsoup
            Document doc = Jsoup.parse(pageSource, url);
            
            // Set output values
            getAttribute("document").setValue(doc);
            getAttribute("error").setValue(null);
            
        } catch (Exception e) {
            getAttribute("document").setValue(null);
            getAttribute("error").setValue(e.getMessage());
        } finally {
            // Always close the driver to free resources
            if (driver != null) {
                driver.quit();
            }
        }
    }
    
    @Override
    public void destroy() {
        // Ensure resources are freed when the node is no longer needed
        if (driver != null) {
            driver.quit();
        }
        super.destroy();
    }
}