package com.bmf.bmfstown.sculpture;

import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.phys.shapes.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/** Dimensions and clipped per-cell silhouettes, in sixteenths of a block.
 * New carvings occupy one column. Archived models retain their original footprint until picked up. */
public enum SculptureForm implements StringRepresentable {
    LEGACY("legacy",1), RESIDENT("resident",3), COW("cow",2), SHEEP("sheep",2), PIG("pig",2), CHICKEN("chicken",2),
    FIGURE("figure",2), OX("ox",2), EWE("ewe",1), HOG("hog",1), HEN("hen",1);
    public static final EnumProperty<SculptureForm> FORM=EnumProperty.create("form",SculptureForm.class);
    private final String id;
    public final int height;
    private final VoxelShape[][] shapes;
    SculptureForm(String id,int height) {
        this.id=id;this.height=height;
        shapes=new VoxelShape[4][height*4];
        for(int k=0;k<4;k++) for(int cell=0;cell<height*4;cell++) shapes[k][cell]=make(k,cell);
    }
    @Override public String getSerializedName(){return id;}
    public boolean narrow(){return ordinal()>=FIGURE.ordinal();}
    public boolean occupies(int cell){return cell>=0 && cell<4*height && (!narrow() || (cell&3)==0);}
    public float figureScale(){return switch(this){case FIGURE->.83F;case OX->.53F;case EWE->.52F;case HOG->.51F;case HEN->.74F;default->1F;};}
    public static SculptureForm of(String subject) {
        return switch(subject){case "minecraft:cow"->OX;case "minecraft:sheep"->EWE;
            case "minecraft:pig"->HOG;case "minecraft:chicken"->HEN;default->FIGURE;};
    }
    public VoxelShape shape(Direction face,int cell){return shapes[face.get2DDataValue()][cell];}
    public static int dx(int cell){return cell & 1;}
    public static int dz(int cell){return cell >> 1 & 1;}
    public static int dy(int cell){return cell >> 2;}
    private VoxelShape make(int turn,int cell) {
        if(id.equals("legacy"))return cell==0?Block.box(1,0,1,15,16,15):Shapes.empty();
        // South faces +Z. The three stair-stepped courses match the renderer.
        boolean small=switch(id){case "figure","ox","ewe","hog","hen"->true;default->false;};
        if(small && (cell&3)!=0)return Shapes.empty();
        VoxelShape whole=small?Shapes.or(Block.box(0,0,0,16,1,16),Block.box(1,1,1,15,3,15),Block.box(.5,3,.5,15.5,4,15.5)):Shapes.or(Block.box(2,0,2,30,2,30),Block.box(3,2,3,29,4,29),Block.box(4,4,4,28,6,28));
        double[][] pieces=switch(id) {
            case "figure","resident"->new double[][]{{12,6,13.8,20,18,18.2},{7.7,18,13.4,24.3,30,19.5},{11.5,30,11.5,20.5,38.5,20.5}};
            case "ox","cow"->new double[][]{{10,6,8,22,18,24},{9.5,16,6,22.5,28,25},{11,21,23,21,30,31},{12,19,27,20,25,32}};
            case "ewe","sheep"->new double[][]{{10.5,6,8,21.5,18,24},{9.5,14,6,22.5,27.5,25},{12,20,22,20,28,30}};
            case "hog","pig"->new double[][]{{11,6,8,21,12,24},{11,11,6,21,20,26},{11.5,13,23,20.5,22,31}};
            default->new double[][]{{13.5,6,13,18.5,12,19},{12.5,10,11,19.5,18,21},{14,15,18,18,22,25}};
        };
        for(double[] b:pieces) {
            double x0=b[0],z0=b[2],x1=b[3],z1=b[5];
            for(int i=0;i<turn;i++){double lo=x0,hi=x1;x0=32-z1;x1=32-z0;z0=lo;z1=hi;}
            double y0=b[1],y1=b[4];
            if(small){double s=switch(id){case "figure"->.83;case "ox"->.53;case "ewe"->.52;case "hog"->.51;default->.74;};
                x0=Math.max(0,8+(x0-16)*s);x1=Math.min(16,8+(x1-16)*s);z0=Math.max(0,8+(z0-16)*s);z1=Math.min(16,8+(z1-16)*s);
                y0=4+(y0-6)*s;y1=4+(y1-6)*s;}
            whole=Shapes.or(whole,Block.box(x0,y0,z0,x1,y1,z1));
        }
        return Shapes.join(whole.move(-dx(cell),-dy(cell),-dz(cell)),Shapes.block(),BooleanOp.AND).optimize();
    }
}
