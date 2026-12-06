package com.frontiercore.bots;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.logging.Logger;
final class PopulationProfile {
 static final ZoneId EAST=ZoneId.of("America/New_York");
 private static final int[] MINUTES={0,90,120,210,480,700,720,780,960,1020,1110,1185,1245,1260,1290,1350,1380,1440};
 private static final int[] BOTS={1080,1180,1150,1040,960,1020,1050,1110,1230,1280,1430,1470,1370,1260,1040,975,1010,1080};
 static int target(ZonedDateTime time){
   ZonedDateTime et=time.withZoneSameInstant(EAST);
   double m=et.toLocalTime().toSecondOfDay()/60.0;
   int i=1;while(m>MINUTES[i])i++;
   double f=(m-MINUTES[i-1])/(MINUTES[i]-MINUTES[i-1]);
   double smooth=f*f*(3-2*f);
   return (int)Math.round(BOTS[i-1]+smooth*(BOTS[i]-BOTS[i-1]));
 }
 static void record(File folder,Logger logger,long millis,int humans,int bots,int target){
   ZonedDateTime et=Instant.ofEpochMilli(millis).atZone(EAST);
   Path path=folder.toPath().resolve("population-"+YearMonth.from(et)+".csv");
   try{
     boolean header=!Files.exists(path)||Files.size(path)==0;
     try(BufferedWriter w=Files.newBufferedWriter(path,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND)){
       if(header){w.write("time_et,humans_online,bots_present,total_present,bot_target");w.newLine();}
       w.write(et.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)+","+humans+","+bots+","+(humans+bots)+","+target);w.newLine();
     }
   }catch(IOException ex){logger.warning("Population sample write failed: "+ex.getMessage());}
 }
}
