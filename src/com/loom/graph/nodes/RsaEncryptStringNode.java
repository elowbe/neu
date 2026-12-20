package com.loom.graph.nodes;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class RsaEncryptStringNode extends Node {
    {
        nodeDescription = "Encrypts a UTF-8 string as one RSA block using a Base64 X.509 public key and returns Base64 ciphertext. Limited to the maximum plaintext size allowed by the RSA key/padding.";
    }

    
    public RsaEncryptStringNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "input", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "publicKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "encrypted", IOState.OUTPUT, false));
    }
    
    @Override
    public void execute() {
        try {
            String input = getAttributeValueAs("input", String.class);
            String publicKeyBase64 = getAttributeValueAs("publicKey", String.class);
            
            if (input == null || publicKeyBase64 == null) {
                getAttribute("encrypted").setValue("Error: Input and public key are required");
                return;
            }
            
            // Decode public key from Base64
            byte[] publicKeyBytes = Base64.getDecoder().decode(publicKeyBase64);
            X509EncodedKeySpec keySpec = new X509EncodedKeySpec(publicKeyBytes);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PublicKey publicKey = keyFactory.generatePublic(keySpec);
            
            // Encrypt the string
            Cipher cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            
            byte[] inputBytes = input.getBytes(StandardCharsets.UTF_8);
            byte[] encryptedBytes = cipher.doFinal(inputBytes);
            
            // Encode encrypted bytes to Base64 string
            String encryptedBase64 = Base64.getEncoder().encodeToString(encryptedBytes);
            
            getAttribute("encrypted").setValue(encryptedBase64);
            
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            getAttribute("encrypted").setValue("Error: Invalid key format - " + e.getMessage());
        } catch (javax.crypto.IllegalBlockSizeException e) {
            getAttribute("encrypted").setValue("Error: Input too large for RSA encryption. Use RSAEncryptBytesNode for large data.");
        } catch (Exception e) {
            getAttribute("encrypted").setValue("Error: " + e.getMessage());
        }
    }
}


