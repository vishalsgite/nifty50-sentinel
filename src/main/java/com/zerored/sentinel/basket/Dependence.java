package com.zerored.sentinel.basket;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Common, contiguous simple-return panel. No pairwise deletion or exposure rescaling. */
public final class Dependence {
    private Dependence() {}
    public record Sample(Instant end,String basis,Map<UUID,Double> returns,Double indexReturn) {}
    public record Matrix(String status,int samples,List<String> axis,double[][] covariance,Double[][] correlation,
                         Double averageCompanyCorrelation,Double basketVariance,boolean psd) {}
    public static Matrix calculate(List<Sample> samples,Map<UUID,Double> exposure,Map<UUID,String> membership,
                                   int window,int minimum,Duration step,String basis) {
        if (minimum<2||window<minimum||window>2048||step.isZero()||step.isNegative()||basis==null||basis.isBlank()
                ||membership.isEmpty()||membership.size()>50||!exposure.keySet().equals(membership.keySet())
                ||exposure.values().stream().anyMatch(x->!positive(x)||x>1e16))
            throw new IllegalArgumentException("Unqualified dependence population");
        var ids=membership.keySet().stream().sorted().toList();
        var sectors=membership.values().stream().distinct().sorted().toList();
        var axis=new ArrayList<String>();
        ids.forEach(id->axis.add(id.toString()));
        axis.add("NIFTY_50");
        sectors.forEach(k->axis.add("sector/"+k));
        int n=axis.size(), count=Math.min(window,samples.size());
        if (count<minimum) return withheld("WARMUP",count);
        var x=new double[n][count];
        var sums=new double[n];
        Instant previous=null;
        int t=0;
        for (var row:samples.subList(samples.size()-count,samples.size())) {
            if (!basis.equals(row.basis)||row.end==null||previous!=null&&!row.end.equals(previous.plus(step)))
                return withheld("MISALIGNED",t);
            if (!membership.keySet().equals(row.returns.keySet())||!valid(row.indexReturn)
                    ||row.returns.values().stream().anyMatch(r->!valid(r))) return withheld("MISSING_RETURN",t);
            previous=row.end;
            for (int i=0;i<ids.size();i++) {
                var id=ids.get(i);
                int j=ids.size()+1+sectors.indexOf(membership.get(id));
                if (t==0) sums[j]+=exposure.get(id);
                x[i][t]=row.returns.get(id);
                x[j][t]+=x[i][t]*exposure.get(id);
            }
            for (int j=ids.size()+1;j<n;j++) x[j][t]/=sums[j];
            x[ids.size()][t++]=row.indexReturn;
        }
        // Shift first to retain small deviations about a large, common level.
        for (var series:x) {
            double origin=series[0];
            for (int k=0;k<count;k++) series[k]-=origin;
            double mean=Arrays.stream(series).average().orElseThrow();
            for (int k=0;k<count;k++) series[k]-=mean;
        }
        var cov=new double[n][n];
        var corr=new Double[n][n];
        double total=0;
        int pairs=0;
        for (int i=0;i<n;i++) {
            for (int j=0;j<=i;j++) cov[i][j]=cov[j][i]=dot(x[i],x[j])/(count-1);
            for (int j=0;j<=i;j++) {
                double denom=Math.sqrt(cov[i][i])*Math.sqrt(cov[j][j]);
                if (denom>0) {
                    corr[i][j]=corr[j][i]=Math.clamp(cov[i][j]/denom,-1,1);
                    if (i<ids.size()&&i!=j) {total+=corr[i][j];pairs++;}
                }
            }
        }
        if (!psd(cov)) return withheld("NON_PSD",count);
        // a' X' X a / (T-1), evaluated as ||Xa||^2 to avoid cancellation near a hedge.
        double[] basket=new double[count];
        for (int k=0;k<count;k++)
            for (int i=0;i<ids.size();i++) basket[k]+=x[i][k]*exposure.get(ids.get(i));
        return new Matrix("AVAILABLE",count,List.copyOf(axis),cov,corr,pairs==0?null:total/pairs,
                dot(basket,basket)/(count-1),true);
    }
    static boolean psd(double[][] matrix) {
        int n=matrix.length;
        double[][] a=Arrays.stream(matrix).map(double[]::clone).toArray(double[][]::new);
        double scale=0;
        for (int i=0;i<n;i++) scale=Math.max(scale,Math.abs(a[i][i]));
        double tolerance=scale*1e-12;
        for (int k=0;k<n;k++) {
            int p=k;
            for (int i=k+1;i<n;i++) if (a[i][i]>a[p][p]) p=i;
            var row=a[k]; a[k]=a[p]; a[p]=row;
            for (var r:a) {double v=r[k];r[k]=r[p];r[p]=v;}
            if (a[k][k]<=tolerance) {
                for (int i=k;i<n;i++) for (int j=k;j<n;j++) if (Math.abs(a[i][j])>tolerance) return false;
                return true;
            }
            for (int i=k+1;i<n;i++) for (int j=k+1;j<n;j++) a[i][j]-=a[i][k]*a[k][j]/a[k][k];
        }
        return true;
    }
    private static double dot(double[] a,double[] b) {
        double sum=0,c=0;
        for (int i=0;i<a.length;i++) {
            double y=a[i]*b[i]-c;
            double t=sum+y;
            c=(t-sum)-y;
            sum=t;
        }
        return sum;
    }
    private static boolean valid(Double r) {return r!=null&&Double.isFinite(r)&&r>-1&&r<1e16;}
    private static boolean positive(Double v) {return v!=null&&Double.isFinite(v)&&v>0;}
    static Matrix withheld(String reason,int n) {return new Matrix(reason,n,List.of(),null,null,null,null,false);}
}
