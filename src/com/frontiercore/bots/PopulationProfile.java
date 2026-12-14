package com.frontiercore.bots;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.util.logging.Logger;
/**
 * Time-of-day target for the AI population. The curve is a weighted blend of player
 * activity across US and international time zones (morning before school, the school
 * dip, the after-school climb, the evening peak and the wind-down before bed), with a
 * weekend lift, so the online count rises and falls like a real community instead of
 * sitting flat. Smooth and continuous. The slow day-over-day growth lives in the ramp
 * (see BotModule); this class only shapes the daily/weekly rhythm.
 */
final class PopulationProfile {
 static final ZoneId EAST=ZoneId.of("America/New_York");
 // Where the players are. Weights are rough shares of the community by region.
 private static final ZoneId[] ZONES={
   ZoneId.of("America/New_York"),ZoneId.of("America/Chicago"),ZoneId.of("America/Denver"),
   ZoneId.of("America/Los_Angeles"),ZoneId.of("Europe/London"),ZoneId.of("Europe/Berlin"),
   ZoneId.of("America/Sao_Paulo"),ZoneId.of("Asia/Manila"),ZoneId.of("Australia/Sydney")};
 private static final double[] WEIGHTS={0.30,0.17,0.06,0.15,0.08,0.07,0.04,0.05,0.04};
 // Local-time activity (0..1) through the day: {hour, level}, smoothstep-interpolated.
 private static final double[][] WEEKDAY={
   {0,0.22},{2,0.10},{5,0.07},{7,0.28},{8.5,0.17},{12,0.23},{14,0.20},{15.5,0.55},
   {17,0.78},{19,0.95},{21,1.0},{22.5,0.78},{23.5,0.48},{24,0.30}};
 private static final double[][] WEEKEND={
   {0,0.48},{2.5,0.24},{5,0.11},{9,0.35},{11,0.56},{13,0.70},{16,0.83},
   {18.5,0.92},{20.5,1.0},{22.5,0.90},{23.5,0.70},{24,0.52}};
 // Online target at the quietest and busiest moments of the week.
 private static final int LOW=580, HIGH=1830;
 // Raw blend range, measured once over a week so the blend maps cleanly onto LOW..HIGH.
 private static final double RAW_MIN, RAW_MAX;
 static {
   double lo=Double.MAX_VALUE, hi=-Double.MAX_VALUE;
   ZonedDateTime t=ZonedDateTime.of(2025,6,2,0,0,0,0,EAST); // any Monday
   for(int i=0;i<7*24*2;i++){                               // every 30 min for a week
     double g=blend(t.plusMinutes(30L*i));
     if(g<lo)lo=g;
     if(g>hi)hi=g;
   }
   RAW_MIN=lo; RAW_MAX=hi;
 }
 private static double sample(double[][] curve,double hour){
   int i=1;
   while(i<curve.length-1 && hour>curve[i][0]) i++;
   double[] a=curve[i-1], b=curve[i];
   double f=(hour-a[0])/(b[0]-a[0]);
   if(f<0)f=0; else if(f>1)f=1;
   double s=f*f*(3-2*f);
   return a[1]+s*(b[1]-a[1]);
 }
 private static double blend(ZonedDateTime time){
   double sum=0, wsum=0;
   for(int z=0;z<ZONES.length;z++){
     ZonedDateTime local=time.withZoneSameInstant(ZONES[z]);
     double hour=local.toLocalTime().toSecondOfDay()/3600.0;
     DayOfWeek d=local.getDayOfWeek();
     boolean weekend=d==DayOfWeek.SATURDAY||d==DayOfWeek.SUNDAY||(d==DayOfWeek.FRIDAY&&hour>=17);
     sum+=WEIGHTS[z]*sample(weekend?WEEKEND:WEEKDAY,hour);
     wsum+=WEIGHTS[z];
   }
   return sum/wsum;
 }
 static int target(ZonedDateTime time){
   double g=(blend(time)-RAW_MIN)/(RAW_MAX-RAW_MIN);
   if(g<0)g=0; else if(g>1)g=1;
   return (int)Math.round(LOW+g*(HIGH-LOW));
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
