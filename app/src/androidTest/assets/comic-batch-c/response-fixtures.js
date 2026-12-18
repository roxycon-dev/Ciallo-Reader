/* Test APK only. Closed-world, original QA responses and images. No real account or network. */
function batchCReply(key,raw,headers,authorized) {
    const url=String(raw), parsed=url.match(/^https:\/\/([^/:@]+)(\/[^?#]*)(?:\?([^#]*))?$/);
    if (!parsed) throw Error("Unsupported fixture URL");
    const host=parsed[1], path=parsed[2], query=parsed[3]||"";
    const ok=value=>({status:200,url,body:typeof value==="string"?value:JSON.stringify(value)});
    const status=code=>({status:code,url,body:"Closed fixture"});
    if (key==="bilimanga" && host==="www.bilimanga.net") {
        function card(cls,name,id=42) {
            return '<a class="'+cls+'" href="/detail/'+id+'.html"><span class="name-alpha">Alpha '+name+
                '</span><span class="name-beta">Beta '+name+'</span></a>';
        }
        if (path==="/search/Denied_1.html" || path==="/read/42/77.html") return status(403);
        if (path==="/search/Fixture_1.html") return ok('<main><section class="search-alpha">'+card("book-layout","search")+
          '</section><section class="search-beta">'+card("book-layout","search")+'</section><aside>'+
          card("book-layout","outside",99)+'</aside></main>');
        if (path==="/detail/42.html") return ok('<div id="bookDetailWrapper"><h1 class="book-title">Owned Bili Work</h1>'+
          '<p class="author-alpha">Alpha Artist</p><p class="author-beta">Beta Artist</p>'+
          '<p class="summary-alpha">Alpha synopsis</p><p class="summary-beta">Beta synopsis</p></div>');
        if (path==="/read/42/catalog") {
            const episode=(field,id,title,work=42)=>'<a class="chapter-'+field+'" href="/read/'+work+'/'+id+'.html">'+title+'</a>';
            return ok(episode("alpha",6,"Alpha episode")+episode("alpha",8,"Stable")+episode("beta",9,"Beta episode")+
              episode("beta",8,"Stable")+episode("beta",9,"Other work",99));
        }
        if (/^\/read\/42\/[689]\.html$/.test(path)) return ok('<main><img class="page-alpha" src="https://www.bilimanga.net/qa/alpha.png">'+
          '<img class="page-beta" src="https://www.bilimanga.net/qa/beta.png"></main>');
        const feed=path.match(/^(\/(?:filter\/FantasyAdventure|top\/(?:weekvisit|lastupdate))\/)([12])\.html$/);
        if (feed) return ok(card("browse-alpha",feed[1]+"p"+feed[2])+card("browse-beta",feed[1]+"p"+feed[2])+
          '<nav><a class="nav-alpha" href="'+feed[1]+'1.html">1</a><a class="nav-beta" href="'+feed[1]+'2.html">2</a>'+
          '<a class="nav-beta" href="/wrong-route/9.html">Outside paging</a></nav>');
    }
    if (key==="vomic") {
        const identity=42, cover="https://www.vomicmh.com/qa/cover.png";
        const work=(id, page, prefix)=>({id,cover,title_alpha:"Alpha "+prefix,title_beta:"Beta "+prefix,
          visible_alpha:"Alpha "+prefix+" p"+page,visible_beta:"Beta "+prefix+" p"+page,
          summary_alpha:"Alpha synopsis",summary_beta:"Beta synopsis",writer_alpha:"Alpha Artist",writer_beta:"Beta Artist",
          updated_at:"2026-08-12T12:34:00Z"});
        const flight=data=>"1:"+JSON.stringify(data);
        if (host==="www.vomicmh.com") {
            if (path==="/so/key/Fixture/1") return ok(flight({result_alpha:[work(identity,1,"search")],
                result_beta:[work(identity,1,"search")],outside:[work(99,1,"outside")]}));
            const category=path.match(/^\/so\/cate\/4\/([12])$/);
            if (category || path==="/") {
                const page=category?Number(category[1]):1, kind=category?"category":"updates";
                const base=work(identity,page,kind);
                const extra=category && page===1 ? Array.from({length:11},(_,i)=>work(101+i,page,kind)): [];
                return ok(flight({browse_alpha:[base],browse_beta:[base].concat(extra),outside:[work(99,1,"outside")]}));
            }
            if (path==="/detail/42") {
                const book=work(identity,1,"work");
                const chapter=(id,title,locked=false)=>({id,car_id:identity,img_num:1,is_vip:locked,chapter_alpha:title,chapter_beta:title});
                if (!authorized) return ok(flight({book}));
                return ok(flight({book,directory_alpha:[chapter(7,"Stable"),chapter(6,"Alpha episode"),chapter(8,"Locked",true)],
                    directory_beta:[chapter(7,"Stable"),chapter(9,"Beta episode"),chapter(8,"Locked",true)],
                    outside:[{...chapter(17,"Other work"),car_id:99}]}));
            }
        }
        if (host==="api.vomicmh.com" && path==="/pics/getImgUrl") {
            if (!authorized || !headers || !String(headers.Authorization||"").startsWith("Bearer "))
                return status(401);
            const rawName=decodeURIComponent(query.replace(/^name=/,""));
            const n=rawName.match(/^42\/([679])-1$/);
            if (!n) throw Error("Protected or mismatched image fixture");
            return ok({code:200,data:"https://www.vomicmh.com/qa/"+(n[1]==="9"?"beta":"alpha")+".png"});
        }
    }
    throw Error("Unexpected closed-world fixture route "+key+":"+host+path);
}
