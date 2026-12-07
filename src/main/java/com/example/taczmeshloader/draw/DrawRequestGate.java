package com.example.taczmeshloader.draw;
/** Per-connection sequence gate; owns no gun state. */
public final class DrawRequestGate {
 private long last=-1;
 private int slot=-1;
 private DrawProfileNetwork.Selected cached;
 public int classify(long nonce,int requestedSlot){if(nonce<=0||nonce<last)return -1;if(nonce==last)return slot==requestedSlot&&cached!=null?0:-1;return 1;}
 public DrawProfileNetwork.Selected cached(){return cached;}
 public void commit(long nonce,int requestedSlot,DrawProfileNetwork.Selected result){last=nonce;slot=requestedSlot;cached=result;}
}
