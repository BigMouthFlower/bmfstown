package com.bmf.bmfstown.client;

import java.util.ArrayList;

/** Shared GUI-space reservations, rebuilt each frame; no persistent UI state. */
public final class TownHudLayout {
    public record Box(int x,int y,int w,int h) {
        boolean overlaps(Box o){return x<o.x+o.w+2 && x+w+2>o.x && y<o.y+o.h+2 && y+h+2>o.y;}
    }
    private static final ArrayList<Box> used=new ArrayList<>();
    public static void reset(){used.clear();}
    public static void reserve(int x,int y,int w,int h){if(w>0&&h>0)used.add(new Box(x,y,w,h));}
    public static Box place(int sw,int bottom,int w,int h,boolean left,int top){
        for(int pass=0;pass<2;pass++)for(int side=0;side<2;side++){
            int x=(side==0)==left?4:sw-4-w;
            for(int y=pass==0?Math.max(4,top):4;y+h<=bottom;){
                Box b=new Box(x,y,w,h); int next=y;
                for(Box taken:used)if(b.overlaps(taken))next=Math.max(next,taken.y+taken.h+2);
                if(next==y){used.add(b);return b;} y=next;
            }
        }
        return null;
    }
    public static int above(int left,int top,int right,int bottom,int anchor){
        Box b=new Box(left,top,right-left,bottom-top);
        for(Box other:used)if(b.overlaps(other))anchor=Math.min(anchor,other.y-2);
        return anchor;
    }
    private TownHudLayout(){}
}
