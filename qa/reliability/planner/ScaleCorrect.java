import java.time.*;
import java.util.*;
import dev.planpick.agent.*;
import dev.planpick.domain.*;
import dev.planpick.route.*;
import dev.planpick.place.*;
import dev.planpick.trip.*;
import dev.planpick.booking.TransportType;
class ScaleCorrect {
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
 static int minutes(GeoPoint a,GeoPoint b){
  double dx=Math.toRadians(a.lat()-b.lat())/2, dy=Math.toRadians(a.lon()-b.lon())/2;
  double x=Math.sin(dx)*Math.sin(dx)+Math.cos(Math.toRadians(a.lat()))*Math.cos(Math.toRadians(b.lat()))*Math.sin(dy)*Math.sin(dy);
  double km=12742.0176*Math.atan2(Math.sqrt(x),Math.sqrt(1-x));
  int walk=(int)Math.ceil(60*km*1.3/4.5);
  return km<=1.2?walk:Math.min(walk,12+(int)Math.ceil(60*km*1.3/22));
 }
 static String bestSeq; static int[] seq=new int[20]; static int bestN,bestScore,bestCost,n;
 static int[][] cost; static int[] open,close,stay;
 static void dfs(int node,int score,int end,int travel){
  int num=Integer.bitCount(score);
  int m=cost[node][n+1];
  if(end+m<=810 && (num>bestN || num==bestN && (score>bestScore||score==bestScore&&travel+m<bestCost))){
    bestSeq=Arrays.toString(Arrays.copyOf(seq,num));bestN=num;bestScore=score;bestCost=travel+m;
  }
  for(int j=0;j<n;j++){
   int key=1<<(n-1-j);
   if((key&score)!=0)continue;
   int move=cost[node][j],leave=Math.max(open[j],end+move)+stay[j];
   if(leave>close[j]||leave>810)continue;
   seq[num]=j;dfs(j,score|key,leave,travel+move);
  }
 }

 static String keys(int mask){var names=new ArrayList<Integer>();for(int i=0;i<n;i++)if((mask&(1<<(n-1-i)))!=0)names.add(i);return names.toString();}
 public static void main(String[] args) {
 for(int size:new int[]{12,13,14,15,16}){
  int fewer=0,rank=0,travel=0,invalid=0; long worst=0;
  for(int k=0;k<50;k++){
   Random r=new Random(203000+k);
   n=size; bestN=bestScore=0;bestCost=Integer.MAX_VALUE;
   var pts=new ArrayList<GeoPoint>(); var arr=new ArrayList<Place>();open=new int[n];close=new int[n];stay=new int[n];
   for(int i=0;i<n;i++){
    GeoPoint pt=new GeoPoint(35.1+r.nextDouble()*.09,129.03+r.nextDouble()*.08);
    pts.add(pt);open[i]=540;close[i]=810;stay[i]=45+r.nextInt(3)*15;
    arr.add(new Place(""+i,"P"+i,"부산",PlaceCategory.ATTRACTION,pt.lat(),pt.lon(),true,stay[i],t("09:00"),t("13:30"),Set.of(),List.of(),"manual"));
   }
   pts.add(station);pts.add(station);cost=new int[n+2][n+2];
   for(int i=0;i<n+2;i++)for(int j=0;j<n+2;j++)cost[i][j]=minutes(pts.get(i),pts.get(j));
   dfs(n,0,540,0);
   var ctx=new PlanningContext(new TripRequest("부산",day,1,t("09:00"),t("13:30"),Pace.PACKED,List.of(),""),provider(arr),Map.of(),new LinkedHashSet<>(arr.stream().map(Place::id).toList()),new TravelConstraints(day.atTime(8,0),day.atTime(15,0),station,"부산역",TransportType.TRAIN,TransportType.TRAIN,station,"도착역"),MoveScenario.BALANCED);
   if (!ctx.windowStart(day).equals(t("09:00"))|| !ctx.windowEnd(day).equals(t("13:30"))) throw new AssertionError(ctx.windowStart(day)+" "+ctx.windowEnd(day));
   long started=System.nanoTime();
   var run=pl.plan(ctx);
   worst=Math.max(worst,(System.nanoTime()-started)/1_000_000);
   int cursor=n,mask=0,min=0,clock=540;
   for(var st:run.draft().days().getFirst().stops()){
    int j=Integer.parseInt(st.placeId()),leg=cost[cursor][j];
    mask|=1<<(n-1-j);min+=leg;cursor=j;
    int scheduled=LocalTime.parse(st.startTime()).toSecondOfDay()/60;
    if(scheduled<Math.max(open[j],clock+leg)||scheduled+st.durationMinutes()>close[j]||st.durationMinutes()!=stay[j])invalid++;
    clock=scheduled+st.durationMinutes();
   }
   min+=cost[cursor][n+1];clock+=cost[cursor][n+1];
   if(clock>810)invalid++;
   if(Integer.bitCount(mask)!=bestN)fewer++;
   else if(mask!=bestScore)rank++;
   else if(min!=bestCost)travel++;
   if((mask!=bestScore||min!=bestCost)&& (fewer+rank+travel<=3 || (fewer==1 && Integer.bitCount(mask)!=bestN)))System.out.println("n="+n+" seed="+(203000+k)+" best order="+bestSeq+" travel="+bestCost+" actual="+run.draft().days().getFirst().stops().stream().map(s -> s.placeId()).toList()+" travel="+min);
  }
  System.out.println("n="+n+" total=50 fewer="+fewer+" lower priority="+rank+" longer travel="+travel+" infeasible="+invalid+" slowest="+worst+"ms");
 }
 stress();
 }

 /** 탐색 한도 측정: 긴 시간창에 짧은 체류의 후보가 몰려 있으면 상태 수가 가장 많이 늘어난다. */
 static void stress(){
  for(int size:new int[]{14,16,18,20,24}){
   Random r=new Random(990000+size);
   var arr=new ArrayList<Place>();
   for(int i=0;i<size;i++)arr.add(new Place("S"+i,"S"+i,"부산",PlaceCategory.ATTRACTION,35.1151+r.nextDouble()*.01,129.0403+r.nextDouble()*.01,true,15,null,null,Set.of(),List.of(),"manual"));
   var ctx=new PlanningContext(new TripRequest("부산",day,1,t("09:00"),t("21:00"),Pace.PACKED,List.of(),""),provider(arr),Map.of(),new LinkedHashSet<>(arr.stream().map(Place::id).toList()),new TravelConstraints(day.atTime(8,0),day.atTime(22,0),station,"부산역",TransportType.TRAIN,TransportType.TRAIN,station,"도착역"),MoveScenario.BALANCED);
   long started=System.nanoTime();
   var run=pl.plan(ctx);
   long ms=(System.nanoTime()-started)/1_000_000;
   boolean limited=run.report().errors().stream().anyMatch(e->e.message().contains("빠른 계산"));
   System.out.println("stress n="+size+" included="+run.draft().days().getFirst().stops().size()+" status="+run.status()+" limitedNote="+limited+" "+ms+"ms");
  }
  // 시간이 짧아 일부만 들어가는 경우: 탐색이 끝났으면 근사 안내가 없어야 하고, 한도에 걸렸으면 안내가 있어야 한다.
  for(int size:new int[]{14,18,22}){
   Random r=new Random(880000+size);
   var arr=new ArrayList<Place>();
   for(int i=0;i<size;i++)arr.add(new Place("T"+i,"T"+i,"부산",PlaceCategory.ATTRACTION,35.1151+r.nextDouble()*.01,129.0403+r.nextDouble()*.01,true,30,null,null,Set.of(),List.of(),"manual"));
   var ctx=new PlanningContext(new TripRequest("부산",day,1,t("09:00"),t("15:00"),Pace.PACKED,List.of(),""),provider(arr),Map.of(),new LinkedHashSet<>(arr.stream().map(Place::id).toList()),new TravelConstraints(day.atTime(8,0),day.atTime(16,0),station,"부산역",TransportType.TRAIN,TransportType.TRAIN,station,"도착역"),MoveScenario.BALANCED);
   long started=System.nanoTime();
   var run=pl.plan(ctx);
   long ms=(System.nanoTime()-started)/1_000_000;
   boolean limited=run.report().errors().stream().anyMatch(e->e.message().contains("빠른 계산"));
   System.out.println("partial n="+size+" included="+run.draft().days().getFirst().stops().size()+" missing="+run.report().errors().size()+" limitedNote="+limited+" "+ms+"ms");
  }
 }
}
