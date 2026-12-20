package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPReply;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.text.SimpleDateFormat;
import java.util.Date;

public class FTPUploadNode extends Node {
    {
        nodeDescription = "Connects to an FTP server using host, port, username, and password and uploads a local file under the chosen remote filename. Returns transfer status, detailed connection log, and errors.";
    }

    private FTPClient ftpClient;
    private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    public FTPUploadNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "ip", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "port", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "username", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "password", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "file-path", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "remote-filename", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "detailed-log", IOState.OUTPUT, false));
        ftpClient = new FTPClient();
        setAttribute("port", 21); // Default FTP port
    }

    @Override
    public void execute() {
        String server = (String) getAttribute("ip").getValue();
        int port = ((Number) getAttribute("port").getValue()).intValue();
        String username = (String) getAttribute("username").getValue();
        String password = (String) getAttribute("password").getValue();
        String filePath = (String) getAttribute("file-path").getValue();
        String remoteFilename = (String) getAttribute("remote-filename").getValue();
        StringBuilder detailedLog = new StringBuilder();

        try {
            // Validate input parameters
            validateInputs(server, port, filePath);
            
            // Connection attempt
            logOperation(detailedLog, "Initiating connection to " + server + ":" + port);
            try {
                ftpClient.connect(server, port);
            } catch (UnknownHostException e) {
                setDetailedError("Host resolution failed", 
                    String.format("Unable to resolve host: %s. Please verify the server address is correct and DNS is functioning. Error: %s", 
                    server, e.getMessage()), detailedLog);
                return;
            } catch (SocketException e) {
                setDetailedError("Socket connection failed",
                    String.format("Failed to establish socket connection to %s:%d. Possible firewall blocking or server unreachable. Error: %s",
                    server, port, e.getMessage()), detailedLog);
                return;
            }

            // Check server response
            int replyCode = ftpClient.getReplyCode();
            logOperation(detailedLog, "Server response code: " + replyCode);
            if (!FTPReply.isPositiveCompletion(replyCode)) {
                setDetailedError("Server connection refused",
                    String.format("FTP server refused connection. Server response code: %d, Server reply: %s",
                    replyCode, ftpClient.getReplyString().trim()), detailedLog);
                return;
            }

            // Login attempt
            logOperation(detailedLog, "Attempting login for user: " + username);
            if (!ftpClient.login(username, password)) {
                setDetailedError("Authentication failed",
                    String.format("Login failed for user '%s'. Server response: %s. Please verify credentials.",
                    username, ftpClient.getReplyString().trim()), detailedLog);
                return;
            }

            // Configure FTP parameters
            logOperation(detailedLog, "Setting up FTP transfer parameters");
            ftpClient.enterLocalPassiveMode();
            ftpClient.setFileType(FTPClient.BINARY_FILE_TYPE);

            // File validation and upload
            File localFile = new File(filePath);
            if (!validateFile(localFile, detailedLog)) {
                return;
            }

            // Perform file upload
            logOperation(detailedLog, String.format("Starting file upload: %s (Size: %d bytes)",
                remoteFilename, localFile.length()));
            
            FileInputStream inputStream = new FileInputStream(localFile);
            boolean success = ftpClient.storeFile(remoteFilename, inputStream);
            inputStream.close();

            if (success) {
                String successMsg = String.format("File uploaded successfully to %s:%d/%s (Size: %d bytes)",
                    server, port, remoteFilename, localFile.length());
                logOperation(detailedLog, successMsg);
                setAttribute("status", "Success");
                setAttribute("error", null);
                setAttribute("detailed-log", detailedLog.toString());
            } else {
                setDetailedError("Upload failed",
                    String.format("Failed to upload file. Server response: %s. Last command status: %d",
                    ftpClient.getReplyString().trim(), ftpClient.getReplyCode()), detailedLog);
            }

        } catch (IOException e) {
            setDetailedError("I/O Error",
                String.format("I/O error during FTP operation: %s. Stack trace: %s",
                e.getMessage(), getStackTraceAsString(e)), detailedLog);
        } finally {
            disconnectFtp(detailedLog);
        }
    }

    private void validateInputs(String server, int port, String filePath) throws IOException {
        if (server == null || server.trim().isEmpty()) {
            throw new IOException("Server IP/hostname cannot be empty");
        }
        if (port < 1 || port > 65535) {
            throw new IOException("Invalid port number: " + port);
        }
        if (filePath == null || filePath.trim().isEmpty()) {
            throw new IOException("File path cannot be empty");
        }
    }

    private boolean validateFile(File localFile, StringBuilder log) {
        if (!localFile.exists()) {
            setDetailedError("File not found",
                String.format("Local file does not exist: %s", localFile.getAbsolutePath()), log);
            return false;
        }
        if (!localFile.isFile()) {
            setDetailedError("Invalid file",
                String.format("Path is not a regular file: %s", localFile.getAbsolutePath()), log);
            return false;
        }
        if (!localFile.canRead()) {
            setDetailedError("File access denied",
                String.format("Cannot read file (check permissions): %s", localFile.getAbsolutePath()), log);
            return false;
        }
        return true;
    }

    private void setDetailedError(String status, String errorMessage, StringBuilder log) {
        logOperation(log, "ERROR: " + errorMessage);
        setAttribute("status", status);
        setAttribute("error", errorMessage);
        setAttribute("detailed-log", log.toString());
    }

    private void logOperation(StringBuilder log, String message) {
        log.append(DATE_FORMAT.format(new Date()))
           .append(" - ")
           .append(message)
           .append("\n");
    }

    private void disconnectFtp(StringBuilder log) {
        try {
            if (ftpClient.isConnected()) {
                logOperation(log, "Disconnecting from FTP server");
                ftpClient.logout();
                ftpClient.disconnect();
            }
        } catch (IOException e) {
            logOperation(log, "Warning: Error during FTP disconnect: " + e.getMessage());
        }
    }

    private String getStackTraceAsString(Exception e) {
        StringBuilder sb = new StringBuilder();
        for (StackTraceElement element : e.getStackTrace()) {
            sb.append("\n    at ")
              .append(element.toString());
        }
        return sb.toString();
    }

    @Override
    public void reset() {
        super.reset();
        try {
            if (ftpClient.isConnected()) {
                ftpClient.disconnect();
            }
        } catch (IOException e) {
            // Ignore on dispose
        }
    }
}