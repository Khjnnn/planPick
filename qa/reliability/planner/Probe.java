import java.time.*;
import java.util.*;
import dev.planpick.agent.*;
import dev.planpick.domain.*;
import dev.planpick.route.*;
import dev.planpick.place.*;
import dev.planpick.trip.*;
import dev.planpick.booking.TransportType;
class Probe {
 static GeoPoint station = new GeoPoint(35.1151,129.0403), nopo=new GeoPoint(35.2835,129.0953);
 static LocalDate day=LocalDate.of(2026,12,17);
 static LocalTime t(String s){return LocalTime.parse(s);}
 static TravelEstimator te=new TravelEstimator();
 static ItineraryValidator valid = new ItineraryValidator(te);
 static BaselinePlanner pl = new BaselinePlanner(new RouteOptimizer(),te,valid);
 static PlaceProvider provider(List<Place> places){return new PlaceProvider(){
  public Optional<GeoPoint> cityCenter(String city){return Optional.of(station);}
  public List<Place> search(PlaceQuery q){return List.of();}
  public Optional<Place> findById(String id){return places.stream().filter(p->p.id().equals(id)).findFirst();}
 };}
 static void testNext(){
 Place rest = new Place("rest","휴식식당","부산",PlaceCategory.FOOD,station.lat(),station.lon(),true,30,t("11:00"),t("21:00"),Set.of(),List.of(),"manual",t("15:00"),t("17:00"),t("19:00"),"게시물");
 TripService ts=new TripService(provider(List.of(rest)),(pt,fr,to)->List.of(),null,null,null,null,null,pl,valid,te,null,new CandidateLookups(null,null));
 BookedTrip b=new BookedTrip("부산",day.atTime(8,0),day.atTime(23,50),"부산역","",station.lat(),station.lon(),t("09:00"),t("23:00"),Pace.NORMAL,MoveScenario.BALANCED,List.of(),"",null,null,null,TransportType.TRAIN,TransportType.TRAIN,"부산역","노포역",false,TripBase.Kind.STATION,"노포역",nopo.lat(),nopo.lon(),null);
 var id = ts.saveReservations(null,b).id();
 ts.manual(id,List.of(new ManualPlanner.Entry(1,"rest",t("12:00"),30)),true);
 ts.confirm(id);
 for(String s:List.of("15:30","19:20","21:01")){
 var next=ts.next(id,1,t(s),null,null);
 System.out.println(s+" "+next.remaining()+" "+next.tip());
 }
 var nav = ts.markStop(id,1,"rest",t("22:45"),null,null,false);
 System.out.println("last: "+nav+" eta required "+te.estimate("x",station,"y",nopo,MoveScenario.BALANCED).recommended().minutes());
 }

 static void multi(){
 TripService ts=new TripService(provider(List.of()),(pt,fr,to)->List.of(),null,null,null,null,null,pl,valid,te,null,new CandidateLookups(null,null));
 BookedTrip b=new BookedTrip("부산",day.atTime(8,0),day.plusDays(1).atTime(15,0),"숙소","",station.lat(),station.lon(),t("09:00"),t("13:00"),Pace.PACKED,MoveScenario.BALANCED,List.of(),"",null,null,null,TransportType.TRAIN,TransportType.TRAIN,"부산역","부산역",false,TripBase.Kind.LODGING,null,null,null,null);
 var id=ts.saveReservations(null,b).id();
 var v=ts.get(id);
 var lengths=new int[]{30,150,45,120,90};
 for(int i=0;i<lengths.length;i++) {
  v=ts.addPlace(id,new TripPlaces.Input("P"+i,PlaceCategory.ATTRACTION,station.lat()+0.00015*(i+1),station.lon(),lengths[i],true,null,false,"",false,null,false,false,List.of()));
 }
 var generated=ts.plan(id,"baseline").plan();
 System.out.println("Automatic "+generated.status()+" "+generated.errors().stream().map(e->e.message()).toList());
 for(var d:generated.days())System.out.println(" D"+d.dayNo()+" "+d.stops().stream().map(s->s.name()+" "+s.start()+"-"+s.end()).toList());
 var entries=new ArrayList<ManualPlanner.Entry>();
 for(int i:new int[]{3,4,0,1,2})entries.add(new ManualPlanner.Entry(i>=3?1:2,v.candidates().get(i).placeId(),null,lengths[i]));
 ts.manual(id,entries,true);
 var manual=ts.confirm(id).plan();
 System.out.println("Manual "+manual.status());
 for(var d:manual.days())System.out.println(" D"+d.dayNo()+" "+d.stops().stream().map(s->s.name()+" "+s.start()+"-"+s.end()).toList()+" return minutes="+d.toLodging().minutes());
 }

 // Independent check using an all-permutation DFS. This model has 1 day, no breaks,
 // 09-17 ordinary non-overnight opening hours and no weather or category preferences.
 static int minutes(GeoPoint a,GeoPoint b){
  double dx=Math.toRadians(a.lat()-b.lat())/2, dy=Math.toRadians(a.lon()-b.lon())/2;
  double x=Math.sin(dx)*Math.sin(dx)+Math.cos(Math.toRadians(a.lat()))*Math.cos(Math.toRadians(b.lat()))*Math.sin(dy)*Math.sin(dy);
  double km=12742.0176*Math.atan2(Math.sqrt(x),Math.sqrt(1-x));
  int walk=(int)Math.ceil(60*km*1.3/4.5);
  return km<=1.2?walk:Math.min(walk,12+(int)Math.ceil(60*km*1.3/22));
 }
 static int bestN,bestScore,bestCost,n;
 static int[][] cost; static int[] open,close,stay;
 static void dfs(int node,int score,int end,int travel){
  int num=Integer.bitCount(score);
  int m=cost[node][n+1];
  if(end+m<=1020 && (num>bestN || num==bestN && (score>bestScore||score==bestScore&&travel+m<bestCost))){
    bestN=num;bestScore=score;bestCost=travel+m;
  }
  for(int j=0;j<n;j++){
   int key=1<<(n-1-j);
   if((key&score)!=0)continue;
   int move=cost[node][j],leave=Math.max(open[j],end+move)+stay[j];
   if(leave>close[j]||leave>1020)continue;
   dfs(j,score|key,leave,travel+move);
  }
 }
 static void compare(){
 Random r=new Random(20261215);
 int failures=0,nonEmpty=0, mismatches=0;
 for(int k=0;k<400;k++){
  n=4+k%4; bestN=bestScore=0;bestCost=Integer.MAX_VALUE;
  GeoPoint end=(k%8<4)?nopo:station;
  var pts=new ArrayList<GeoPoint>(); var arr=new ArrayList<Place>();
  open=new int[n];close=new int[n];stay=new int[n];
  for(int i=0;i<n;i++){
   GeoPoint pt=new GeoPoint(station.lat()+r.nextDouble()*.08,station.lon()+r.nextDouble()*.08);
   pts.add(pt);
   open[i]=540+r.nextInt(8)*30;close[i]=Math.min(1020,open[i]+60+r.nextInt(16)*30);stay[i]=15+r.nextInt(7)*15;
   arr.add(new Place(""+i,"p"+i,"부산",PlaceCategory.ATTRACTION,pt.lat(),pt.lon(),true,stay[i],LocalTime.ofSecondOfDay(open[i]*60),LocalTime.ofSecondOfDay(close[i]*60),Set.of(),List.of(),"manual"));
  }
  pts.add(station);pts.add(end);cost=new int[n+2][n+2];
  for(int i=0;i<n+2;i++)for(int j=0;j<n+2;j++)cost[i][j]=minutes(pts.get(i),pts.get(j));
  dfs(n,0,540,0);
  var ctx=new PlanningContext(new TripRequest("부산",day,1,t("09:00"),t("17:00"),Pace.PACKED,List.of(),""),provider(arr),Map.of(),new LinkedHashSet<>(arr.stream().map(Place::id).toList()),new TravelConstraints(day.atTime(8,0),day.atTime(18,0),station,"부산역",TransportType.TRAIN,TransportType.TRAIN,end,"도착역"),MoveScenario.BALANCED);
  var run=pl.plan(ctx);
  int cursor=n,mask=0,min=0,clock=540;
  for(var st:run.draft().days().getFirst().stops()){
   int j=Integer.parseInt(st.placeId()),leg=cost[cursor][j];
   mask|=1<<(n-1-j);min+=leg;cursor=j;
   int scheduled=LocalTime.parse(st.startTime()).toSecondOfDay()/60;
   if(scheduled<Math.max(open[j],clock+leg)||scheduled+st.durationMinutes()>close[j])failures++;
   clock=scheduled+st.durationMinutes();
  }
  if(bestN>0)nonEmpty++;
  min+=cost[cursor][n+1];clock+=cost[cursor][n+1];
  if(clock>1020||mask!=bestScore)mismatches++;
  else if(min!=bestCost)failures++;
 }
 System.out.println("400 independent day trip oracle, 4-7 stops, balanced, no meals/weather; "+nonEmpty+" non-empty, selection or return issues="+mismatches+", travel or time issues="+failures);
 for(int k:new int[]{9,10,11,12,13}){
  var arr=new ArrayList<Place>();
  for(int i=0;i<k;i++)arr.add(new Place("P"+i,"P"+i,"부산",PlaceCategory.ATTRACTION,station.lat()+.00015*(i+1),station.lon(),true,30,null,null,Set.of(),List.of(),"manual"));
  var ctx=new PlanningContext(new TripRequest("부산",day,1,t("09:00"),t("18:00"),Pace.PACKED,List.of(),""),provider(arr),Map.of(),new LinkedHashSet<>(arr.stream().map(Place::id).toList()),new TravelConstraints(day.atTime(8,0),day.atTime(19,0),station,"부산역",TransportType.TRAIN,TransportType.TRAIN,nopo,"노포역"),MoveScenario.BALANCED);
  var start=System.nanoTime();var ans=pl.plan(ctx);
  System.out.println(k+" stops => "+ans.draft().days().getFirst().stops().size()+" included, "+((System.nanoTime()-start)/1000000.0)+" ms");
 }
 }
 static GeoPoint hakata=new GeoPoint(33.5897,130.4207);
 /** D05: 하카타역 14시 시작, 18:20 기차, 후쿠오카타워 야경 60분과 식당. 당일치기와 1박 2일을 함께 본다. */
 static void nightView(){
  Place tower=new Place("tower","후쿠오카타워","후쿠오카",PlaceCategory.NIGHTVIEW,33.5933,130.3515,true,60,t("09:30"),t("22:00"),Set.of(),List.of(),"manual");
  Place ramen=new Place("ramen","라멘집","후쿠오카",PlaceCategory.FOOD,33.5903,130.4150,true,45,t("11:00"),t("22:00"),Set.of(),List.of(),"manual");
  for(int days:new int[]{1,2}){
   var arr=List.of(tower,ramen);
   var ctx=new PlanningContext(new TripRequest("후쿠오카",day,days,t("09:00"),t("22:00"),Pace.NORMAL,List.of(),""),provider(arr),Map.of(),new LinkedHashSet<>(List.of("tower","ramen")),
    days==1?new TravelConstraints(day.atTime(14,0),day.atTime(18,20),hakata,"하카타역",TransportType.TRAIN,TransportType.TRAIN,hakata,"하카타역")
           :new TravelConstraints(day.atTime(14,0),day.plusDays(1).atTime(18,20),hakata,"하카타 숙소",TransportType.TRAIN,TransportType.TRAIN),MoveScenario.BALANCED);
   var run=pl.plan(ctx);
   System.out.println("D05 days="+days+" "+run.status()+" window "+ctx.windowStart(day)+"-"+ctx.windowEnd(day));
   for(var d:run.draft().days())System.out.println("  "+d.date()+" "+d.stops().stream().map(x->x.placeId()+" "+x.startTime()+"+"+x.durationMinutes()+" "+x.note()).toList());
   run.report().errors().forEach(e->System.out.println("  E "+e.code()+" "+e.message()));
   run.report().warnings().forEach(e->System.out.println("  W "+e.code()+" "+e.message()));
  }
 }
 /** D06: 15시에 여는 식당과 숙소 출발 시각, 대기 표시 */
 static void waits(){
  Place late=new Place("late","늦게여는식당","부산",PlaceCategory.FOOD,35.1251,129.0403,true,60,t("15:00"),t("23:00"),Set.of(),List.of(),"manual");
  Place museum=new Place("museum","박물관","부산",PlaceCategory.CULTURE,35.1171,129.0403,true,60,t("09:00"),t("18:00"),Set.of(),List.of(),"manual");
  var arr=List.of(museum,late);
  var ctx=new PlanningContext(new TripRequest("부산",day,1,t("09:00"),t("21:00"),Pace.NORMAL,List.of(),""),provider(arr),Map.of(),new LinkedHashSet<>(List.of("museum","late")),
    new TravelConstraints(day.atTime(8,0),day.atTime(22,0),station,"부산역",TransportType.TRAIN,TransportType.TRAIN,station,"부산역"),MoveScenario.BALANCED);
  var run=pl.plan(ctx);
  for(var d:run.draft().days())System.out.println("D06 "+d.stops().stream().map(x->x.placeId()+" "+x.startTime()+"+"+x.durationMinutes()+" "+x.note()).toList());
  run.report().warnings().forEach(e->System.out.println("  W "+e.code()+" "+e.message()));
  // 첫 장소만 늦게 시작: 숙소 대기와 출발 시각
  var ctx2=new PlanningContext(new TripRequest("부산",day,1,t("09:00"),t("21:00"),Pace.NORMAL,List.of(),""),provider(List.of(late)),Map.of(),new LinkedHashSet<>(List.of("late")),
    new TravelConstraints(day.atTime(8,0),day.atTime(22,0),station,"부산역",TransportType.TRAIN,TransportType.TRAIN,station,"부산역"),MoveScenario.BALANCED);
  var run2=pl.plan(ctx2);
  for(var d:run2.draft().days())System.out.println("D06b "+d.stops().stream().map(x->x.placeId()+" "+x.startTime()+"+"+x.durationMinutes()+" "+x.note()).toList());
  run2.report().warnings().forEach(e->System.out.println("  W "+e.code()+" "+e.message()));
 }
 public static void main(String[] a){
  if(a.length>0&&a[0].equals("d05")){nightView();waits();return;}
  testNext();multi();compare();nightView();waits();}
}
