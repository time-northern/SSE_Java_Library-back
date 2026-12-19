package com.sse.library.ai;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.sse.library.common.SqlRows;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VectorIndexServiceTest {
    @Test
    void openVideoLinkRemovesOldVectorsWithoutReadingPdf() {
        SqlRows sql = mock(SqlRows.class);
        AiClient ai = mock(AiClient.class);
        VectorStore store = mock(VectorStore.class);
        PdfText pdf = mock(PdfText.class);
        BigInteger id = BigInteger.valueOf(102);
        when(sql.find(anyString(), eq(id))).thenReturn(Optional.of(new SqlRows.Row(Map.of(
                "type", "video", "url", "https://storage.example.test/files/private.pdf"))));
        VectorIndexService index = new VectorIndexService(sql, ai, store, pdf);
        try {
            index.refresh(id);
            verify(store).replace(false, id, List.of(), List.of());
            verify(store).replace(true, id, List.of(), List.of());
            verifyNoInteractions(ai, pdf);
        } finally {
            index.close();
        }
    }
}
