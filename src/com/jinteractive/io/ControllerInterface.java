package com.jinteractive.io;
public interface ControllerInterface {
    public void APressed();
    public void BPressed();
    public void XPressed();
    public void YPressed();
    
    public void RBPressed();
    public void LBPressed();

    public void leftStickPressed();
    public void rightStickPressed();
    public void leftTrigger(float val);
    public void rightTrigger(float val);
    
    public void upPressed();
    public void downPressed();
    public void leftPressed();
    public void rightPressed();
    
    public void startPressed();
    public void selectPressed();
    
    public void leftStickX(float val);
    public void leftStickY(float val);
    public void rightStickX(float val);
    public void rightStickY(float val);
 
}
