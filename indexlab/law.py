"""Finite laws in index points. Integer multiplicities make mass and CDF edges exact."""
from dataclasses import dataclass
import numpy as np
from .data import CFG, require


@dataclass(frozen=True)
class Law:
    points: np.ndarray
    mass: np.ndarray

    def __post_init__(self):
        require(self.points.ndim==1 and self.points.shape==self.mass.shape and len(self.points)>0
                and np.isfinite(self.points).all() and self.mass.dtype==np.int64
                and (self.mass>0).all() and self.mass.max()*float(len(self.mass))<1e15, "INVALID_LAW")

    @classmethod
    def uniform(cls, points):
        return cls(np.asarray(points,float),np.ones(len(points),dtype=np.int64))

    def describe(self,price):
        x,m = self.points,self.mass
        require(np.isfinite(price) and price>0 and x.min()>-price and np.isfinite(price+x.max()),"INDEX_SUPPORT")
        total = int(m.sum())
        band = max(1.,price*.0001)
        down,up = int(m[x < -band].sum()),int(m[x > band].sum())
        counts = np.array([down,total-down-up,up])
        p = counts/total
        order = np.argsort(x)
        ranks = (total*np.array([5,10,50,90,95],dtype=np.int64)+99)//100
        q = x[order[np.searchsorted(np.cumsum(m[order]),ranks)]]
        mean = float(m@x/total)
        var = float(m@((x-mean)**2)/total)
        top = sorted(counts)
        uncertain = 100*top[-1]<45*total or 100*(top[-1]-top[-2])<5*total
        return dict(meanReturn=mean/price,meanPoints=mean,meanLevel=price+mean,medianLevel=float(price+q[2]),
                    expectedAbsolutePoints=float(m@abs(x)/total),variancePoints=var,
                    probabilities=p.tolist(),quantiles=(q/price).tolist(),levels=(price+q).tolist(),
                    central80=(price+q[[1,3]]).tolist(),central90=(price+q[[0,4]]).tolist(),
                    direction="UNCERTAIN" if uncertain else ("DOWN","NEUTRAL","UP")[p.argmax()],
                    bandPoints=band)

    def verify(self,price,summary):
        require(summary==self.describe(price),"CONTRADICTORY_FORECAST")


def mix(bottom,direct,fraction):
    require(fraction in CFG["hybridBottomMass"],"BLEND_POLICY")
    k = int(fraction*4)
    return Law(np.r_[bottom.points,direct.points],
               np.r_[bottom.mass*k*direct.mass.sum(),direct.mass*(4-k)*bottom.mass.sum()])


def validate_covariance(matrix):
    require(matrix.ndim==2 and matrix.shape[0]==matrix.shape[1] and np.isfinite(matrix).all()
            and np.allclose(matrix,matrix.T,atol=1e-12,rtol=0),"ASYMMETRIC_OR_INVALID")
    eigen = np.linalg.eigvalsh(matrix)
    require(eigen[0]>=-1e-11*max(1.,eigen[-1]),"NON_PSD")
    return eigen


def covariance(rows,mass):
    require(rows.ndim==2 and len(rows)>=2 and np.isfinite(rows).all() and (mass>0).all()
            and mass.shape==(len(rows),),"INCOMPLETE_VECTORS")
    weight = mass/mass.sum()
    z = rows-weight@rows
    cov = (z.T*weight)@z
    validate_covariance(cov)
    return cov


class Coupling:
    """An aligned empirical component and a stratified product approximation with identical marginals."""
    def __init__(self, vectors, seed):
        a = np.asarray(vectors,float)
        require(a.ndim==2 and len(a)>=2 and np.isfinite(a).all(),"INVALID_RESIDUALS")
        n,d = a.shape
        rng = np.random.default_rng(seed)
        k = CFG["replicates"]
        self.aligned = a
        self.product = np.column_stack([np.concatenate([rng.permutation(col) for _ in range(k)])
                                        for col in a.T])
        self.mass = np.repeat(np.array([4*k,1],dtype=np.int64),[n,n*k])
        self.joint = np.vstack((a,self.product))
        self.cov = covariance(self.joint,self.mass)
        std = np.sqrt(self.cov.diagonal())
        active = np.ptp(a,axis=0)>1e-13
        self.diagnostics = dict(rows=n,constant=np.flatnonzero(~active).tolist(),replicates=k)
        if active.any():
            corr = self.cov[np.ix_(active,active)]/np.outer(std[active],std[active])
            eig = validate_covariance(corr)
            self.diagnostics.update(minEigen=float(eig[0]),maxEigen=float(eig[-1]),
                    condition=float(eig[-1]/eig[0]) if eig[0]>1e-12 else None,
                    meanOffDiagonal=float(corr[~np.eye(len(corr),dtype=bool)].mean()) if len(corr)>1 else None)

    def project(self,location,scale,exposure):
        require(scale.shape==location.shape==exposure.shape==(self.joint.shape[1]-1,)
                and np.isfinite([location,scale,exposure]).all() and (scale>0).all() and (exposure>0).all(),
                "EXPOSURE")
        require((location+scale*self.aligned[:,:-1].min(0)>-1).all(),"COMPANY_SUPPORT")
        slope = np.r_[scale*exposure,1.]
        offset = exposure@location
        bottom = Law(offset+self.joint@slope,self.mass)
        product = Law.uniform(offset+self.product@slope)
        variance = float(slope@self.cov@slope)
        independent = float(np.square(slope)@self.cov.diagonal())
        half = product.points[:len(product.points)//2]
        return bottom,product,dict(variance=variance,independentVariance=independent,
                permutationError=float(product.points.var()-independent),
                halfError=float(half.var()-independent),
                residualVariance=float(self.cov[-1,-1]),crossTerm=float(2*slope[:-1]@self.cov[:-1,-1]))
