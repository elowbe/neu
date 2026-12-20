package com.loom.graph.nodes;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class RsaKeyPairGeneratorNode extends Node {
    {
        nodeDescription = "Generates an RSA key pair, defaulting invalid or missing key sizes to 2048 bits, and returns Base64 X.509 public-key and PKCS#8 private-key encodings.";
    }

    
    public RsaKeyPairGeneratorNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Number.class, "keySize", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "publicKey", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "privateKey", IOState.OUTPUT, false));
    }
    
    @Override
    public void execute() {
        try {
            // Get key size (default 2048 bits)
            Number keySizeValue = getAttributeValueAs("keySize", Number.class);
            int keySize = keySizeValue != null ? keySizeValue.intValue() : 2048;
            
            // Validate key size
            if (keySize < 512 || keySize > 4096) {
                keySize = 2048; // Default to 2048 if invalid
            }
            
            // Generate RSA key pair
            KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
            keyGen.initialize(keySize);
            KeyPair keyPair = keyGen.generateKeyPair();
            
            // Encode keys to Base64 strings
            String publicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded());
            String privateKeyBase64 = Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded());
            
            // Set output values
            getAttribute("publicKey").setValue(publicKeyBase64);
            getAttribute("privateKey").setValue(privateKeyBase64);
            
        } catch (NoSuchAlgorithmException e) {
            getAttribute("publicKey").setValue("Error: " + e.getMessage());
            getAttribute("privateKey").setValue("Error: " + e.getMessage());
        } catch (Exception e) {
            getAttribute("publicKey").setValue("Error: " + e.getMessage());
            getAttribute("privateKey").setValue("Error: " + e.getMessage());
        }
    }
}


