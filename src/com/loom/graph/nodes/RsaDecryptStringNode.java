package com.loom.graph.nodes;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class RsaDecryptStringNode extends Node {
    {
        nodeDescription = "Base64-decodes a single RSA ciphertext block and decrypts it with a Base64 PKCS#8 private key, returning UTF-8 plaintext or an error string.";
    }

    
    public RsaDecryptStringNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "encrypted", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "privateKey", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "decrypted", IOState.OUTPUT, false));
    }
    
    @Override
    public void execute() {
        try {
            String encryptedBase64 = getAttributeValueAs("encrypted", String.class);
            String privateKeyBase64 = getAttributeValueAs("privateKey", String.class);
            
            if (encryptedBase64 == null || privateKeyBase64 == null) {
                getAttribute("decrypted").setValue("Error: Encrypted data and private key are required");
                return;
            }
            
            // Decode private key from Base64
            byte[] privateKeyBytes = Base64.getDecoder().decode(privateKeyBase64);
            PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(privateKeyBytes);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PrivateKey privateKey = keyFactory.generatePrivate(keySpec);
            
            // Decode encrypted data from Base64
            byte[] encryptedBytes = Base64.getDecoder().decode(encryptedBase64);
            
            // Decrypt the data
            Cipher cipher = Cipher.getInstance("RSA");
            cipher.init(Cipher.DECRYPT_MODE, privateKey);
            byte[] decryptedBytes = cipher.doFinal(encryptedBytes);
            
            // Convert decrypted bytes to string
            String decrypted = new String(decryptedBytes, StandardCharsets.UTF_8);
            
            getAttribute("decrypted").setValue(decrypted);
            
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            getAttribute("decrypted").setValue("Error: Invalid key format - " + e.getMessage());
        } catch (javax.crypto.BadPaddingException e) {
            getAttribute("decrypted").setValue("Error: Decryption failed - wrong key or corrupted data");
        } catch (Exception e) {
            getAttribute("decrypted").setValue("Error: " + e.getMessage());
        }
    }
}


