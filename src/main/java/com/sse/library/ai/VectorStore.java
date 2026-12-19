package com.sse.library.ai;

import java.math.BigInteger;
import java.net.URI;
import java.util.*;
import java.util.concurrent.TimeUnit;

import com.sse.library.config.LibraryProperties;
import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.DataType;
import io.milvus.param.*;
import io.milvus.param.collection.*;
import io.milvus.param.dml.*;
import io.milvus.param.index.CreateIndexParam;
import io.milvus.response.SearchResultsWrapper;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
public class VectorStore {
    public record Hit(BigInteger id,String content) {}
    private final LibraryProperties.Milvus settings;
    private MilvusServiceClient client;
    private final Set<String> loaded=new HashSet<>();

    public VectorStore(LibraryProperties properties) { this.settings=properties.milvus(); }

    private synchronized MilvusServiceClient client() {
        if (client==null) {
            if (settings.address()==null || settings.address().isBlank()) throw new IllegalStateException("Milvus not configured");
            URI uri=URI.create(settings.address().contains("://")?settings.address():"http://"+settings.address());
            client=new MilvusServiceClient(ConnectParam.newBuilder().withHost(uri.getHost())
                    .withPort(uri.getPort()==-1?19530:uri.getPort()).withConnectTimeout(5,TimeUnit.SECONDS)
                    .withRpcDeadline(20,TimeUnit.SECONDS).build());
        }
        return client;
    }

    private synchronized String collection(boolean book) {
        String name=book?settings.bookCollection():settings.knowledgeCollection();
        String field=book?"book_id":"file_id";
        if (!loaded.contains(name)) {
            var c=client();
            if (!checked(c.hasCollection(HasCollectionParam.newBuilder().withCollectionName(name).build()))) {
                checked(c.createCollection(CreateCollectionParam.newBuilder().withCollectionName(name).withShardsNum(2)
                        .addFieldType(FieldType.newBuilder().withName("id").withDataType(DataType.Int64).withPrimaryKey(true).withAutoID(true).build())
                        .addFieldType(FieldType.newBuilder().withName(field).withDataType(DataType.Int64).build())
                        .addFieldType(FieldType.newBuilder().withName("content").withDataType(DataType.VarChar).withMaxLength(65535).build())
                        .addFieldType(FieldType.newBuilder().withName("vector").withDataType(DataType.FloatVector).withDimension(settings.vectorDimension()).build()).build()));
                checked(c.createIndex(CreateIndexParam.newBuilder().withCollectionName(name).withFieldName("vector")
                        .withIndexType(IndexType.HNSW).withMetricType(MetricType.L2).withExtraParam("{\"M\":8,\"efConstruction\":96}").build()));
            }
            checked(c.loadCollection(LoadCollectionParam.newBuilder().withCollectionName(name).withSyncLoad(true).build()));
            loaded.add(name);
        }
        return name;
    }

    public List<Hit> search(boolean book,List<Float> vector,int limit) {
        String name=collection(book), field=book?"book_id":"file_id";
        var result=checked(client().search(SearchParam.newBuilder().withCollectionName(name).withVectorFieldName("vector")
                .withFloatVectors(List.of(vector)).withMetricType(MetricType.L2).withTopK(limit)
                .withParams("{\"ef\":74}").withOutFields(List.of(field,"content")).build()));
        var wrapper=new SearchResultsWrapper(result.getResults());
        List<?> ids=wrapper.getFieldData(field,0), contents=wrapper.getFieldData("content",0);
        List<Hit> hits=new ArrayList<>();
        for (int i=0;i<ids.size();i++) hits.add(new Hit(new BigInteger(ids.get(i).toString()),contents.get(i).toString()));
        return hits;
    }

    public void replace(boolean book,BigInteger id,List<String> texts,List<List<Float>> vectors) {
        long value=id.longValueExact();
        String name=collection(book), field=book?"book_id":"file_id";
        var c=client();
        checked(c.delete(DeleteParam.newBuilder().withCollectionName(name).withExpr(field+" == "+value).build()));
        if (!texts.isEmpty()) {
            checked(c.insert(InsertParam.newBuilder().withCollectionName(name).withFields(List.of(
                    new InsertParam.Field(field,Collections.nCopies(texts.size(),value)),
                    new InsertParam.Field("content",texts),new InsertParam.Field("vector",vectors))).build()));
        }
        checked(c.flush(FlushParam.newBuilder().addCollectionName(name).withSyncFlush(true).build()));
    }

    private static <T> T checked(R<T> response) {
        if (response.getStatus()!=0) throw new IllegalStateException("Milvus request failed");
        return response.getData();
    }

    @PreDestroy
    public synchronized void close() {
        if (client!=null) try { client.close(5); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
    }
}
