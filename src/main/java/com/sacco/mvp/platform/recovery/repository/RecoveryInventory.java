package com.sacco.mvp.platform.recovery.repository;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;

@Component
public class RecoveryInventory {
    public record Relation(String name,String rule,List<String> columns) {
        public boolean excluded() { return "exclude".equals(rule); }
        public String columnList() { return columns.stream().map(RecoveryInventory::identifier).collect(Collectors.joining(",")); }
    }
    private static final String SCOPE="current_setting('app.recovery_institution')";
    private final Map<String,Relation> relations;

    public RecoveryInventory() throws IOException {
        var inventory=new ClassPathResource("recovery/institution-inventory-v1.txt");
        var map=new TreeMap<String,Relation>();
        try (var input=inventory.getInputStream()) {
            String data=new String(input.readAllBytes(),StandardCharsets.UTF_8).replace("\ufeff","");
            for (String line:data.lines().filter(v->!v.isBlank()&&!v.startsWith("#")).toList()) {
                String[] fields=line.split("\\|",-1);
                if (fields.length!=3 || !fields[0].matches("(public|accounting_archive)\\.[a-z_][a-z_0-9]+"))
                    throw new IOException("Invalid recovery inventory");
                List<String> columns=fields[2].isBlank()?List.of():List.of(fields[2].split(","));
                if (map.put(fields[0],new Relation(fields[0],fields[1],columns))!=null)
                    throw new IOException("Duplicate recovery relation");
            }
        }
        relations=Collections.unmodifiableMap(map);
    }

    public List<Relation> included() {
        return relations.values().stream().filter(r->!r.excluded()).toList();
    }

    public List<Relation> dataRelations(Connection connection) throws SQLException {
        var generated=new HashMap<String,Set<String>>();
        try (var statement=connection.createStatement();var rows=statement.executeQuery("""
            select n.nspname||'.'||c.relname,a.attname
            from pg_attribute a join pg_class c on c.oid=a.attrelid join pg_namespace n on n.oid=c.relnamespace
            where a.attgenerated<>'' and not a.attisdropped and n.nspname in ('public','accounting_archive')
            """)) {
            while (rows.next()) generated.computeIfAbsent(rows.getString(1),name->new HashSet<>()).add(rows.getString(2));
        }
        return included().stream().map(r->new Relation(r.name(),r.rule(),
            r.columns().stream().filter(column->!generated.getOrDefault(r.name(),Set.of()).contains(column)).toList())).toList();
    }

    public void verify(Connection connection) throws SQLException {
        var actual=new TreeMap<String,List<String>>();
        try (var s=connection.createStatement();
             var rs=s.executeQuery("""
                 select n.nspname||'.'||c.relname relation,a.attname
                 from pg_class c join pg_namespace n on n.oid=c.relnamespace
                 join pg_attribute a on a.attrelid=c.oid and a.attnum>0 and not a.attisdropped
                 where n.nspname in ('public','accounting_archive') and c.relkind in ('r','p')
                 order by relation,a.attnum
                 """)) {
            while (rs.next()) actual.computeIfAbsent(rs.getString(1),key->new ArrayList<>()).add(rs.getString(2));
        }
        if (!actual.keySet().equals(relations.keySet()) || included().stream().anyMatch(r->!r.columns().equals(actual.get(r.name()))))
            throw new SQLException("Institution recovery inventory does not match the database schema");
    }

    public String scopedRows(Connection source,Relation relation) throws SQLException {
        String predicate=scope(relation,"t");
        if (relation.name().equals("public.members")) {
            var references=memberReferences(source);
            predicate+=" or t.id in ("+references+")";
        }
        return "select "+relation.columns().stream().map(c->projection(relation,c)).collect(Collectors.joining(","))
            +" from "+relation.name()+" t where ("+predicate+")";
    }

    public String uploads() {
        return "select storage_key,sha256,size_bytes from public.stored_uploads t where storage_backend='LOCAL_FILE' and ("
            +scope(relations.get("public.stored_uploads"),"t")+") order by t.id";
    }

    public String ordered(Connection connection,Relation relation,String select) throws SQLException {
        var order=new ArrayList<String>();
        try (var statement=connection.prepareStatement("""
            select a.attname from pg_index i
             join lateral unnest(i.indkey) with ordinality k(num,position) on true
             join pg_attribute a on a.attrelid=i.indrelid and a.attnum=k.num
            where i.indisprimary and i.indrelid=?::regclass order by k.position
            """)) {
            statement.setString(1,relation.name());
            try (var rows=statement.executeQuery()) {
                while (rows.next()) order.add("r."+identifier(rows.getString(1))+"::text collate \"C\"");
            }
        }
        return "select * from ("+select+") r order by "+(order.isEmpty()?"row_to_json(r)::text collate \"C\"":String.join(",",order));
    }

    private String memberReferences(Connection connection) throws SQLException {
        var references=new ArrayList<String>();
        references.add("select actor_member_id from public.audit_log where sacco_id="+SCOPE);
        try (var s=connection.createStatement();var rs=s.executeQuery("""
            select n.nspname||'.'||t.relname name,a.attname
            from pg_constraint f join pg_class t on t.oid=f.conrelid join pg_namespace n on n.oid=t.relnamespace
            join lateral unnest(f.conkey,f.confkey) k(child,parent) on true
            join pg_attribute a on a.attrelid=t.oid and a.attnum=k.child
            join pg_attribute parent on parent.attrelid=f.confrelid and parent.attnum=k.parent
            where f.contype='f' and f.confrelid='public.members'::regclass and parent.attname='id'
            """)) {
            while(rs.next()) {
                Relation other=relations.get(rs.getString(1));
                if (other!=null && !other.excluded()) references.add("select t."+identifier(rs.getString(2))
                    +" from "+other.name()+" t where "+scope(other,"t"));
            }
        }
        return references.stream().distinct().collect(Collectors.joining(" union all "));
    }

    private String scope(Relation relation,String alias) {
        String rule=relation.rule();
        if ("tenant".equals(rule)) return alias+".sacco_id="+SCOPE;
        if ("upload".equals(rule)) return """
            (%1$s.owner_type='MEMBER' and %1$s.owner_id in (select id::text from public.members where sacco_id=%2$s))
            or (%1$s.owner_type='LOAN_APPLICATION' and %1$s.owner_id in (select id::text from public.loan_applications where sacco_id=%2$s))
            """.formatted(alias,SCOPE);
        if ("format".equals(rule)) return alias+".id in (select format_id from accounting_archive.regulatory_statement_submissions where sacco_id="+SCOPE+")";
        var fields=rule.split(":");
        if (fields.length!=3) throw new IllegalStateException("Missing recovery ownership rule");
        String qualified=fields[1].contains(".")?fields[1]:"public."+fields[1];
        Relation parent=relations.get(qualified);
        if (parent==null || parent.excluded()) throw new IllegalStateException("Invalid recovery owner");
        String next=alias+"p";
        return alias+"."+identifier(fields[0])+" in (select "+next+"."+identifier(fields[2])+" from "
            +parent.name()+" "+next+" where ("+scope(parent,next)+"))";
    }

    private static String projection(Relation relation,String column) {
        String field="t."+identifier(column);
        String replacement=null;
        if (relation.name().equals("public.members")) {
            if (column.equals("password_hash")) replacement="'RECOVERY_DISABLED'";
            else {
                String masked=switch(column) {
                    case "id" -> field;
                    case "created_at" -> "'1970-01-01 00:00:00+00'::timestamptz";
                    case "full_name" -> "'Historical actor'";
                    case "member_no" -> "'RECOVERY-'||t.id";
                    case "position" -> "'MEMBER'";
                    case "status" -> "'INACTIVE'";
                    case "staff_access_status" -> "'NONE'";
                    case "client_portal_enabled","platform_setup_required","is_member" -> "false";
                    case "rank" -> "0";
                    default -> "null";
                };
                replacement="case when t.sacco_id="+SCOPE+" then "+field+" else "+masked+" end";
            }
        } else if (column.equals("code_hash")) replacement="repeat('0',64)";
        else if (relation.name().equals("public.audit_log") && Set.of("after_state","before_state","request_metadata").contains(column))
            replacement="public.recovery_redact_credentials("+field+"::jsonb)";
        return replacement==null?field:replacement+" as "+identifier(column);
    }

    static String identifier(String name) {
        if (!name.matches("[a-z_][a-z_0-9]*")) throw new IllegalArgumentException("Invalid schema identifier");
        return "\""+name+"\"";
    }
}
