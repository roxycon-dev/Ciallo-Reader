/* Test-APK only: closed-world synthetic responses. Never performs any network. */
function batchAResponse(key, url, headers) {
    if (headers && (headers.Authorization || headers.Cookie)) throw Error("Anonymous fixture expected");
    const parsed = String(url).match(/^https:\/\/([^/@:]+)(\/[^?#]*)(?:\?([^#]*))?$/);
    if (!parsed) throw Error("Unexpected test URL");
    const host=parsed[1], path=decodeURIComponent(parsed[2]), query={};
    for (const pair of (parsed[3] || "").split("&")) if (pair) {
        const offset=pair.indexOf("=");
        query[decodeURIComponent(pair.substring(0,offset))]=decodeURIComponent(pair.substring(offset+1));
    }
    const html = body => "<script>var Mcpath={};</script>" + body;
    const body = value => ({status:200,url,body:typeof value === "string" ? value : JSON.stringify(value)});
    const json = value => body({code:200,data:value});
    if (key==="aimanhua") {
        if (host!=="mh.iqtao.cn" && host!=="www.alipaypay.com") throw Error("Unexpected test host");
        const cards=(rows)=>rows.map(item=>'<article class="comic-card"><h3><a href="/'+item[0]+'.html">'+item[1]+'</a></h3></article>').join("");
        const anchor=[772424873,"魔棒物语"];
        if (path.startsWith("/search/")) {
            const word=path.slice(8);
            const source={
              "魔棒物语":[anchor], "步天歌":[],
              "Song of The Sky Pacers":[[615458339,"诺尔的情歌"],[177021944,"浴火重生"]],
              "Bu Tian Ge":[[244476512,"囚笼正传"],[77292441,"错位的霸权"],[58801291,"囚笼之爱"],[758682,"面纱里的影"]],
              "Batch Fixture":[[42,"First original result"],[43,"Second original result"]]
            };
            if (!(word in source)) throw Error("Unexpected test query");
            const rows=source[word];
            return body(html('<main class="shelf-main"><h1>搜索结果</h1><section class="search-alpha">'+cards(rows)+
              '</section><section class="search-beta">'+cards(word==="Batch Fixture"?rows.slice().reverse():rows)+
              '</section><aside class="recommendations">'+cards([[99,"Outside recommendations"]])+
              '</aside><p class="empty-results">没有找到匹配的漫画。</p></main>'));
        }
        if (path==="/") {
            return body(html('<div class="spot"><div class="slides">'+
              '<a class="slide-alpha" href="/42.html"><p class="kicker">编辑推荐</p><div class="feature-caption"><h2>Editor Alpha</h2></div></a>'+
              '<a class="slide-beta" href="/772424873.html"><p class="kicker">编辑推荐</p><div class="feature-caption"><h2>Editor Beta</h2></div></a>'+
              '<a class="slide-beta" href="/99.html"><p class="kicker">广告</p><div class="feature-caption"><h2>Ignored</h2></div></a>'+
              '</div></div>'));
        }
        if (/^\/(?:category(?:\/tags\/(?:Old|New))?|custom\/(?:hot|week|update))(?:\/page\/2)?$/.test(path)) {
            const root=path.replace(/\/page\/2$/,"");
            const main={"/category":"漫画大全","/category/tags/Old":"Old","/category/tags/New":"New",
              "/custom/hot":"人气榜","/custom/week":"周读榜","/custom/update":"更新榜"}[root];
            const page2=path!==root;
            return body(html('<main class="shelf-main"><h1>'+main+'</h1>'+
              '<div class="genres-alpha"><a href="/category/tags/Old">Old</a></div>'+
              '<div class="genres-beta"><a href="/category/tags/New">New</a></div>'+
              '<div class="list-alpha">'+cards([[42,"List Alpha"]])+'</div>'+
              '<div class="list-beta">'+cards([page2?anchor:[43,"List Beta"]])+'</div>'+
              '<div class="pager-alpha"><a href="/custom/week/page/9">Other path</a></div>'+
              '<div class="pager-beta"><a href="'+root+'/page/2">2</a></div></main>'));
        }
        if (path==="/772424873.html" || path==="/42.html" || path==="/43.html") {
            const id=path.slice(1,-5);
            return body(html('<main data-comic-id="'+id+'"><section class="work-intro"><h1>Fixture work '+id+'</h1>'+
              '<div class="credits-alpha">Alpha Artist<span>连载</span><time>2025-01-01</time></div>'+
              '<div class="credits-beta">Beta Artist<span>完结</span><time>2026-03-05</time></div>'+
              '<p class="synopsis-alpha">Alpha synopsis</p><p class="synopsis-beta">Beta synopsis</p>'+
              '</section><aside><p class="synopsis-beta">Outside metadata</p></aside></main>'));
        }
        if (path==="/index.php/api/comic/chapter") {
            if (!/^(?:42|43|772424873)$/.test(query.mid)) throw Error("Unexpected work");
            const ch=(id,name,paid)=>({link:"/"+query.mid+"/"+id+".html",name,pnum:1,price:paid,vip:0,cion:0});
            return body({code:1,chapters_alpha:[ch(7,"Stable chapter",0),ch(6,"Alpha episode",0),ch(8,"Locked",1)],
              chapters_beta:[ch(7,"Stable chapter",0),ch(9,"Beta episode",0),ch(8,"Locked",1)]});
        }
        if (/^\/(?:42|43|772424873)\/(?:6|7|9)\.html$/.test(path)) {
            return body(html('<ul id="comicContain"><li class="page-alpha"><img src="https://dm.iqtao.cn/qa/alpha.png"></li>'+
              '<li class="page-beta"><img src="https://dm.iqtao.cn/qa/beta.png"></li></ul>'));
        }
    } else if (key==="xipi") {
        if (host==="m.hipmh.com") {
            if (path==="/") return body('<a class="browse-link" href="/category/fixture-area">Fixture region</a>'+
              '<a class="browse-link" href="/genre/fixture-genre">Fixture genre</a>');
            if (path==="/category/fixture-area" || path==="/genre/fixture-genre")
                return body('<div class="filter-alpha" data-category-id="11" data-genre-id="15"></div>'+
                  '<div class="filter-beta" data-category-id="21" data-genre-id="25"></div>');
            throw Error("Unexpected fixture HTML route");
        }
        if (host!=="hipapi1.s3file.top") throw Error("Unexpected test host");
        const mid="bTo0Mg";
        const h={"6":"bTo0Mi1jOjY-fixture","7":"bTo0Mi1jOjc-fixture","8":"bTo0Mi1jOjg-fixture","9":"bTo0Mi1jOjk-fixture"};
        const card=title=>({id:mid,title,status:query.status || "ongoing",vertical_image_url:"/fixture.png",authors:[{name:"Test"}]});
        if (path==="/v1/search" && query.q==="Batch Fixture") {
            return json({found_alpha:[card("Search Alpha")],found_pages_alpha:1,found_beta:[card("Search Beta")],found_pages_beta:2});
        }
        if (path==="/v1/mangas") {
            if (!["updated","popular","latest"].includes(query.sort) || !["1","2"].includes(query.page) || query.per_page!=="18")
                throw Error("Incorrect browse request");
            const marker=query.sort+"-"+(query.status || "all")+"-p"+query.page+
              (query.category?"-region"+query.category:"")+(query.genre?"-genre"+query.genre:"");
            return json({browse_alpha:[card("Alpha "+marker)],browse_beta:[card("Beta "+marker)],browse_pages_alpha:1,browse_pages_beta:2});
        }
        if (path==="/v1/manga" && query.mid===mid) {
            return json({id:42,title:"Fixture work 42",summary_alpha:"Alpha synopsis",summary_beta:"Beta synopsis",
              by_alpha:[{name:"Alpha Artist"}],by_beta:[{name:"Beta Artist"}],
              regions_alpha:[{name:"Alpha Region"}],regions_beta:[{name:"Beta Region"}],
              genres_alpha:[{name:"Alpha Genre"}],genres_beta:[{name:"Beta Genre"}]});
        }
        if (path==="/v1/manga/chapters" && query.mid===mid) {
            if (!["1","2"].includes(query.page) || query.per_page!=="50" || query.order!=="desc") throw Error("Wrong chapter paging");
            const ch=(n,title,lock)=>({hid:h[n],title,requires_login:lock});
            return json({page:Number(query.page),total_pages:2,total:3,
              chapters_alpha:query.page==="1"?[ch(8,"Locked",true),ch(6,"Alpha episode",false)]:[ch(7,"Stable chapter",false)],
              chapters_beta:query.page==="1"?[ch(8,"Locked",true),ch(9,"Beta episode",false)]:[ch(7,"Stable chapter",false)]});
        }
        if (path==="/v2/chapter") {
            // Original synthetic payload from the pre-existing adapter test. No upstream comic bytes.
            const pages="qM97IrG39qwjQ3wXD0QnAVxqPf4sDiJmwTRnOz3K2kpL0kM3JogXlrOvloA2z0QZ7";
            const raw={"Yzo2-fixture":[6,"Alpha episode"],"Yzo3-fixture":[7,"Stable chapter"],"Yzo5-fixture":[9,"Beta episode"]}[query.hid];
            if (!raw) throw Error("Wrong or protected chapter");
            const result={manga_id:42,chapter_id:raw[0],chapter_title:raw[1],sid:1,order_id:77,line:raw[0]===9?1:9};
            if (raw[0]!==9) result.pages_alpha=pages;
            if (raw[0]!==6) result.pages_beta=pages;
            return json(result);
        }
    }
    throw Error("Unexpected fixture route "+key+":"+host+path);
}
