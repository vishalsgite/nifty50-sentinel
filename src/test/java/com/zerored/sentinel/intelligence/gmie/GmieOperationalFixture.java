package com.zerored.sentinel.intelligence.gmie;

import com.sun.net.httpserver.HttpsServer;
import com.sun.net.httpserver.HttpsConfigurator;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceQuery;

public final class GmieOperationalFixture {
    private GmieOperationalFixture() {}

    public static List<GmieInstallation> plans(ReferenceQuery.Response<List<ReferenceData.Member>> authority,Instant expiry) {
        var members=authority.data();
        var taxonomy=authority.membership().taxonomy();
        var sectors=members.stream().map(ReferenceData.Member::sectorId).distinct().sorted().toList();
        return java.util.stream.IntStream.range(0,2).mapToObj(page->{
            var companies=new LinkedHashMap<String,GmieInstallation.Company>();
            members.subList(page*25,(page+1)*25).forEach(m->companies.put("company-"+m.companyId(),
                    new GmieInstallation.Company(m.companyId(),m.issuerId(),m.securityId(),m.isin(),m.primaryListing().id())));
            var scoped=new LinkedHashMap<String,GmieInstallation.Sector>();
            for (int i=page;i<sectors.size();i+=2) {
                var id=sectors.get(i);
                scoped.put("sector-"+id,new GmieInstallation.Sector(taxonomy.id(),taxonomy.version(),id));
            }
            var targets=new LinkedHashMap<String,GmieFixtureClient.Target>();
            companies.keySet().forEach(key->targets.put(key,GmieFixtureClient.Target.COMPANY));
            scoped.keySet().forEach(key->targets.put(key,GmieFixtureClient.Target.SECTOR));
            var plan=new GmieFixtureClient.Plan(java.util.UUID.randomUUID(),GmieWire.V1,"fixture-constituent-reader",
                    "fixture-policy","fixture-plan-"+page,java.util.Set.of(5,10),targets,Map.of(),expiry);
            return new GmieInstallation(plan,authority.provenance().editionId(),"fixture-gmie-authority",
                    "invented-retention",expiry,"SENTINEL_GMIE_TOKEN_FIXTURE",companies,scoped);
        }).toList();
    }

    public static byte[] response(GmieInstallation installation,GmieFixtureClient.Request request,Instant generated,
                                  List<GmieWire.Row> extra) {
        var plan=installation.plan();
        var decision=request.decision().toString();
        var expiry=plan.expires().toString();
        var mode="SYNTHETIC";
        var audience="CONSTITUENT_ENGINE";
        var horizon="MINUTES:"+request.minutes();
        var id=GmieWire.decisionId(plan.schema(),mode,audience,plan.recipient(),plan.policy(),decision,horizon,null,plan.scope());
        var rows=new java.util.ArrayList<GmieWire.Row>();
        plan.targets().forEach((key,kind)->{
            var fields=new LinkedHashMap<String,String>(Map.of("authorityVersion",installation.upstreamAuthority(),
                    "effectiveMembership","MEMBER","decisionMembership","MEMBER","coverageSufficient","true"));
            if (kind==GmieFixtureClient.Target.SECTOR) {
                fields.put("taxonomy",installation.sectors().get(key).taxonomy());
                fields.put("taxonomyVersion",installation.sectors().get(key).version());
            }
            rows.add(new GmieWire.Row(kind.name(),key,key,null,"QUALIFIED",fields,
                    List.of(new GmieWire.Evidence("fixture-authority",null,List.of(),
                            request.decision().minusSeconds(1).toString(),Map.of()))));
        });
        rows.addAll(extra);
        var state=GmieWire.State.AVAILABLE;
        var frame=new GmieWire.Frame(plan.schema(),mode,audience,plan.recipient(),plan.policy(),"NIFTY",decision,horizon,
                null,plan.scope(),id,GmieWire.assessmentId(id,state,expiry,rows),request.attempt(),generated.toString(),expiry,state,rows);
        return ReferenceFormat.mapper().writeValueAsBytes(frame);
    }

    public static GmieFixtureClient.Result receipt(GmieInstallation installation,GmieProgress.Claim claim,
                                                   Instant received,List<GmieWire.Row> extra) {
        var request=claim.request(installation);
        return GmieFixtureClient.accept(request,response(installation,request,claim.decision(),extra),received);
    }

    public static HttpsServer https(Path keyStore,String password) throws Exception {
        var tool=Path.of(System.getProperty("java.home"),"bin","keytool");
        var cert=new ProcessBuilder(tool.toString(),"-genkeypair","-alias","fixture","-storetype","PKCS12","-keystore",
                keyStore.toString(),"-storepass",password,"-keyalg","RSA","-keysize","2048","-dname","CN=127.0.0.1",
                "-ext","SAN=ip:127.0.0.1","-validity","2","-noprompt").redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!cert.waitFor(15,TimeUnit.SECONDS)||cert.exitValue()!=0) throw new IllegalStateException("Fixture TLS generation failed");
        var store=KeyStore.getInstance("PKCS12");
        try (var input=Files.newInputStream(keyStore)) { store.load(input,password.toCharArray()); }
        var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store,password.toCharArray());
        var tls=SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(),null,null);
        var server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        return server;
    }
}
