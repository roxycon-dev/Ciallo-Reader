/* androidTest only: never performs requests or uses upstream artwork. */
function batchBReply(key, raw, headers) {
    if (headers && (headers.Cookie || headers.Authorization)) throw Error("Anonymous fixture expected");
    const r=String(raw).match(/^https:\/\/([^/:@]+)(\/[^?#]*)(?:\?([^#]*))?$/);
    if (!r) throw Error("Invalid fixture URL");
    const host=r[1], path=r[2], q={};
    for (const p of (r[3]||"").split("&")) if (p) {
        const n=p.indexOf("="); q[decodeURIComponent(p.substring(0,n))]=decodeURIComponent(p.substring(n+1));
    }
    const reply=x=>({status:200,url:raw,body:typeof x==="string"?x:JSON.stringify(x)});
    const mark=html=>'<script>var Mcpath={};</script>'+html;
    if (key==="pufei" && host==="www.pufeimh.com") {
        const slug="/comic/batch-b";
        const card=(name,url=slug)=>({name,url,chapter_nums:2,hits:19,author:"Artist"});
        if (path==="/index.php/api/data/comic") {
            if (q.callback!=="pufei" || q["type[order]"]!=="hits") throw Error("Wrong public list coordinates");
            if (q.size==="300") return reply("pufei("+JSON.stringify({code:1,
                search_alpha:[card("Fixture Alpha")],search_beta:[card("Fixture Beta")],
                outside:[card("Fixture recommendation","/comic/ignored")]})+");");
            if (!["1","2"].includes(q.size) || !["1","2"].includes(q.page)) throw Error("Wrong native pagination");
            const suffix="-p"+q.page+(q["type[tags]"]?"-tag"+q["type[tags]"]:"");
            return reply({code:1,browse_alpha:[card("Alpha"+suffix)],
                browse_beta:[card("Beta"+suffix),...(q.page==="1"?[card("Other","/comic/other")]:[])]});
        }
        if (path==="/category") return reply('<div><a class="facet-alpha" href="/category/tags/11">Old genre</a>'+
            '<a class="facet-beta" href="/category/tags/21">New genre</a></div>');
        if (path===slug) return reply('<div class="detail-info"><h1 class="detail-info-title">Owned Pufei Work</h1>'+
            '<span class="author-alpha">Alpha Artist</span><span class="author-beta">Beta Artist</span>'+
            '<p class="summary-alpha">Alpha synopsis</p><p class="summary-beta">Beta synopsis</p></div>'+
            '<script>var auditPath="/api/hits/comic/42";</script><div class="detail-list">'+
            '<div class="chapters-alpha"><a href="/chapter/42-7.html">Stable</a><a href="/chapter/42-6.html">Alpha episode</a></div>'+
            '<div class="chapters-beta"><a href="/chapter/42-7.html">Stable</a><a href="/chapter/42-9.html">Beta episode</a>'+
            '<a href="/chapter/99-9.html">Unrelated work</a></div></div>');
        if (/^\/chapter\/42-[679]\.html$/.test(path)) return reply('<script>var params="AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";</script>');
        if (path==="/chapter/42-8.html") return {status:403,url:raw,body:"Closed synthetic chapter"};
    }
    if (key==="nineteen" && host==="m.sxchex.com") {
        const row=(cls,id,title)=>'<li class="'+cls+'"><a href="/comic/'+id+'"><p class="title">'+title+'</p></a></li>';
        if (path==="/search" && q.key==="Fixture") return reply(mark('<ul class="comic-sort">'+
            row("search-alpha",42,"Search Alpha")+row("search-beta",42,"Search Beta")+'</ul><aside>'+
            row("search-beta",99,"Outside list")+'</aside>'));
        if (path==="/category/") return reply(mark('<div class="sort-class-container">'+
            '<a class="facet-alpha" href="/category/city/11">Old region</a><a class="facet-beta" href="/category/city/21">New region</a>'+
            '<a class="facet-alpha" href="/category/tags/15">Old topic</a><a class="facet-beta" href="/category/tags/25">New topic</a></div>'));
        if (path==="/custom/update" || /\/page\/[12]$/.test(path)) {
            const pg=q.page || path.slice(-1);
            const route=path.replace(/\/page\/[12]$/,"");
            const suffix=(route==="/custom/update"?"?page=":"/page/");
            return reply(mark('<ul class="comic-sort">'+row("browse-alpha",42,"Alpha "+route+" p"+pg)+
              row("browse-beta",42,"Beta "+route+" p"+pg)+'</ul><a class="nav-alpha" href="'+route+suffix+'1">1</a>'+
              '<a class="nav-beta" href="'+route+suffix+'2">2</a><a class="nav-beta" href="/invalid/page/9">Other route</a>'));
        }
        if (path==="/comic/42") return reply(mark('<div class="comic-detail"><h1 class="name">Owned 19 Work</h1>'+
            '<div class="author-alpha">Alpha Artist</div><div class="author-beta">Beta Artist</div>'+
            '<div class="summary-alpha">Alpha synopsis</div><div class="summary-beta">Beta synopsis</div>'+
            '<div class="topics-alpha"><a href="/category/tags/15">Alpha topic</a></div>'+
            '<div class="topics-beta"><a href="/category/tags/25">Beta topic</a>'+
            '<a href="https://untrusted.invalid/category/tags/25">Outside topic</a></div></div>'));
        if (path==="/api/comic/chapter" && q.mid==="42") {
            const c=(id,name,price)=>({link:"/chapter/"+id,name,price,vip:0,cion:0});
            return reply({code:1,chapters_alpha:[c(7,"Stable",0),c(6,"Alpha episode",0),c(8,"Locked",1)],
                chapters_beta:[c(7,"Stable",0),c(9,"Beta episode",0),c(8,"Locked",1)]});
        }
        if (/^\/chapter\/[679]$/.test(path)) return reply(mark('<script>readPic(42,'+path.slice(-1)+',0,0);</script>'+
            '<div class="page-index__btn"><span class="count">1</span></div><div class="rd-article-wr">'+
            '<div class="pages-alpha" data-index="1"><img data-original="https://m.sxchex.com/qa/alpha.png"></div>'+
            '<div class="pages-beta" data-index="1"><img data-original="https://m.sxchex.com/qa/beta.png"></div></div>'));
        if (path==="/chapter/8") throw Error("Protected 19 chapter must be rejected before any request");
    }
    throw Error("Unexpected closed-world route "+key+" "+host+path);
}
function batchBPufeiPublicArray() {
    // Browser payload decoder seam used only with the dummy all-zero byte envelope above.
    // Fixture exercises the actual adapter's shape, public flags and selected images key.
    return {host:"www.pufeimh.com",pages_alpha:["https://www.pufeimh.com/qa/alpha.png"],
        pages_beta:["https://www.pufeimh.com/qa/beta.png"]};
}
